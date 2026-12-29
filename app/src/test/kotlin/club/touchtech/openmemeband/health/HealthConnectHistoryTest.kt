package club.touchtech.openmemeband.health

import android.content.Context
import android.content.ContextWrapper
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ActivityIntensityRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.testing.stubs.Stub
import androidx.health.connect.client.time.TimeRangeFilter
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.ManualSample
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.TrainingPlan
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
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
        listOf("sleep_marks.json", "sleep_adjustments.json", "typed_body.json").forEach { File(app.filesDir, it).delete() }
        store = HealthStore(app)
        connect = FakeHealthConnect()
        export = opened().apply { enabled = true }
    }

    @After
    fun close() = store.close()

    /** As after the app was opened: all it knows is what it wrote down. */
    private fun opened() = HealthConnectExport(app, store, connect) { 180 }

    private fun ago(days: Int) = hour - days * 86_400L

    private fun ran(start: Long, sport: Int = 1, file: Int = 22, vo2: Int? = null) = store.putWorkout(
        HealthStore.Workout(
            start = start, end = start + 1_800, tz = -10_800, sport = sport, fileSubtype = file, durationS = 1_800, distanceM = 5_010, kcal = 301,
            avgHr = 141, maxHr = 172, minHr = 91, steps = null, avgPaceS = null, avgCadence = null, ascentM = 40, descentM = null, load = null, effect = null,
            vo2max = vo2,
        ),
        "band",
    )

    /** What the band read, minute by minute, in the workout that began at [start]: a pulse, how fast it was, and the steps or the turns of the pedals. */
    private fun read(start: Long) = store.putSamples(start, List(30) { HealthStore.Sample(start + it * 60, hr = 120 + it, speed = 2.8, cadence = 80) })

    private fun rode(start: Long, vo2: Int? = null) = ran(start, sport = 6, file = 23, vo2 = vo2)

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

    /** All that this app has there by its name, but for when it was sent. */
    private suspend fun FakeHealthConnect.told(): Map<String, String> = TYPES.flatMap { type ->
        HealthConnectSources.readAll(fake, type, 0, FAR, app.packageName) { r: Record -> r }
    }.associate { it.metadata.clientRecordId!!.removePrefix("health-traxk-") to it.toString().replace(it.metadata.toString(), "") }

    /** Of these, what goes under [kind]. */
    private fun <T> Map<String, T>.of(kind: String) = filterKeys { it.substringBefore('-') in NAMES.getValue(kind) }

    private fun assertSame(message: String, expected: Map<String, String>, there: Map<String, String>) {
        assertEquals("$message: missing", emptySet<Any>(), expected.entries - there.entries)
        assertEquals("$message: too much", emptySet<Any>(), there.entries - expected.entries)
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

    /**
     * More than half a year of someone, drawn, with some of all there is to send and nothing of it at a full hour, where one piece ends and the next begins.
     * Of some of the workouts and the nights another app has its own.
     */
    private inner class Life(private val random: Random) {
        private fun some(every: Int, hours: Int) = (0..200 step every).filter { random.nextInt(4) > 0 }.map { ago(it) + hours * 3_600 + random.nextLong(3_600) }

        /** By it the pieces begin at any time of the day. */
        private val first = ago(210) + random.nextLong(24) * 3_600

        val runs = some(every = 4, hours = 0).onEach { start ->
            val vo2 = random.nextInt(40, 50).takeIf { random.nextBoolean() }
            if (random.nextInt(4) == 0) rode(start, vo2) else ran(start, vo2 = vo2)
            if (random.nextInt(3) > 0) read(start)
            if (random.nextInt(3) == 0) store.putRoute(start, List(9) { HealthStore.Point(start + it * 200, -23.5 + it * 1e-4, -46.6, 760.0, 5.0) }, source = 1)
        }
        val nights = some(every = 3, hours = -11).onEach { start ->
            slept(start)
            store.putHrv(HealthStore.Hrv(start, start + 7 * 3_600, -10_800, random.nextInt(20, 90).toDouble(), 84, 80), "band")
        }
        val lifts = some(every = 40, hours = 6).onEach(::lifted)
        val days = some(every = 2, hours = 0).map { Math.floorDiv(it - 10_800, 86_400L) * 86_400 + 10_800 }.distinct()
            .onEach { store.putSummary(DailySummary(it, -10_800, restingHr = random.nextInt(45, 60)), it + 86_000) }

        /** In the walks, which begin at a full minute. */
        val steps = (some(every = 5, hours = 4) + first).sumOf { at ->
            val each = random.nextInt(1, 180)
            store.putMinutes(-10_800, List(10) { MinuteSample(at / 60 * 60 + it * 60, steps = each, distanceM = each / 2, activeKcal = 4, heartRate = 100, spo2 = 90 + it) })
            each * 10L
        }
        val theirRuns = runs.filter { random.nextInt(5) == 0 }
        private val theirNights = nights.filter { random.nextInt(5) == 0 }
        val myWorkouts = workouts(runs - theirRuns.toSet()) + lifts.map { "strength-$it" }
        val myNights = nights(nights - theirNights.toSet())

        /** What goes of the nights and of the days whoever else has them. */
        private val figures = (nights.flatMap { listOf("breathing-$it", "hrv-$it") } + days.map { "rhr-$it" }).toSet()

        init {
            some(every = 20, hours = 9).forEach { store.putManual(listOf(ManualSample(it, ManualKind.HEART_RATE, 71), ManualSample(it + 60, ManualKind.SPO2, 96))) }
            WellbeingStore.save(app, Wellbeing.Breathing(ago(70), 180, "box", null, null, null, null))
            val measured = (listOf(0) + some(every = 30, hours = 2).indices).flatMapIndexed { place, month ->
                val at = LocalDateTime.ofEpochSecond(ago(month * 30 + 1), 0, ZoneOffset.ofHours(-3))
                listOf(
                    BodyReading(at, 80.0 + place / 10.0, fat = 28.1, muscle = 31.9, visceral = 11, bmr = 1717, bmi = 27.0, number = place + 1),
                    PressureReading(at, 121 + place, 78, 61, moved = false, irregular = false, cuffWell = true, wristWell = true),
                )
            }
            some(every = 35, hours = 5).reversed().forEachIndexed { place, at -> TypedBodyStore.typed(app, 78f + place, (170 + place).takeIf { place % 2 == 0 }, at) }
            // Mi Fitness told of a VO2 max with no workout, on days when no run here has that number.
            some(every = 25, hours = 7).forEach { store.writableDatabase.execSQL("INSERT INTO vo2max (ts, value, level) VALUES (?, ?, NULL)", arrayOf<Any>(it, 39)) }
            store.putOmron(measured.mapIndexed { place, it -> OmronRecord(place, byteArrayOf(place.toByte()), it) }, OmronOwner("5f1c09aa", 0), ZoneOffset.ofHours(-3))
        }

        suspend fun othersIn(connect: FakeHealthConnect) {
            theirRuns.forEach { anotherAppHas(it, connect = connect) }
            theirNights.forEach { anotherAppHas(it, night = true, connect = connect) }
        }

        /** What an empty Health Connect has of it once it got all of it without a stop. */
        suspend fun allAtOnce(): Map<String, String> {
            app.getSharedPreferences("new_health_connect", Context.MODE_PRIVATE).edit().clear().commit()
            val elsewhere = object : ContextWrapper(app) {
                override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("new_$name", mode)
            }
            val empty = FakeHealthConnect(installation = "new").also { othersIn(it) }
            assertTrue(HealthConnectExport(elsewhere, store, empty) { 180 }.exportAll().startsWith("Exported"))
            val hidden = store.hiddenSleeps().flatMap { listOf("breathing-${it.start}", "hrv-${it.start}") }.toSet()
            return empty.told().also { assertEquals(figures - hidden, (it.of("breathing") + it.of("HRV") + it.of("resting HR")).keys) }
        }
    }

    /** A history that is cut, refused or left with the app closed, at any call of any piece, for as long as it takes. */
    private inner class Stumbling(private val random: Random, name: String) {
        val told = StringBuilder(name)

        /** In which pieces each record went, or was taken back. */
        val sent = HashMap<String, MutableSet<Long?>>()
        val takenBack = HashSet<String>()

        /** Each time it stops after [most] calls or before. */
        suspend fun goOn(most: Int) {
            var stops = 0
            while (export.history.value != null) {
                assertTrue("$told goes on for ever", stops++ < 500)
                once(most) { while (export.history.value != null && export.sendHistory()) Unit }
            }
        }

        /** Something [sends], and stops after [most] calls or before. What happens [meanwhile] happens at one of them, or once it stopped. */
        suspend fun once(most: Int, meanwhile: (() -> Unit)? = null, sends: suspend () -> Unit) = coroutineScope {
            var left = random.nextInt(1, most)
            val how = random.nextInt(3)
            var due = meanwhile
            var until = if (due == null) 0 else random.nextInt(most)
            val sending = launch(start = CoroutineStart.LAZY) { sends() }
            connect.onCall = { call ->
                call.sends.forEach { sent.getOrPut(it.removePrefix("health-traxk-"), ::HashSet) += export.history.value?.next }
                call.takesBack.mapTo(takenBack) { it.removePrefix("health-traxk-") }
                if (until-- == 0) due?.invoke().also { due = null }
                if (left-- == 0) when (how) {
                    0 -> sending.cancel()
                    1 -> throw IllegalStateException("busy")
                    else -> connect.closed = true
                }
            }
            sending.join()
            connect.onCall = {}
            connect.closed = false
            due?.invoke()
            if (left < 0) told.append(listOf(" cut", " refused", " closed")[how])
            if (random.nextBoolean()) export = opened()
        }
    }

    private fun drawn(what: suspend (seed: Int, random: Random, life: Life) -> Unit) = runBlocking {
        for (seed in 1..LIVES) {
            close()
            open()
            val random = Random(seed)
            what(seed, random, Life(random).also { it.othersIn(connect) })
        }
    }

    @Test
    fun `wherever it stops, all of it is there in the end, and only the piece it was in goes again`() = drawn { seed, random, life ->
        val way = Stumbling(random, "life $seed:")
        export.askForHistory()
        way.goOn(most = 60)
        assertEquals("${way.told}", life.myWorkouts, workoutsThere())
        assertEquals("${way.told}", life.myNights, nightsThere())
        assertEquals("${way.told}", life.steps, connect.there<StepsRecord>().sumOf { it.count })
        assertEquals("${way.told}: in more than one piece", emptyMap<String, Any>(), way.sent.filterValues { it.size > 1 })
        val there = connect.told()
        assertEquals("${way.told}", NAMES.keys.associateWith { there.of(it).size }, NAMES.keys.associateWith(::counted))
        assertSame("${way.told}", life.allAtOnce(), there)
    }

    /** What the button beside each kind sends. */
    @Test
    fun `wherever it stops, all of one kind is there in the end, and nothing of the others went or was taken back`() = drawn { seed, random, life ->
        val kind = NAMES.keys.elementAt(seed % NAMES.size)
        val way = Stumbling(random, "life $seed, $kind:")
        export.askForHistory(kind)
        way.goOn(most = 12)
        val there = connect.told()
        val all = life.allAtOnce()
        assertTrue("${way.told} there is none", all.of(kind).isNotEmpty())
        assertSame("${way.told}", all.of(kind), there)
        assertEquals("${way.told}: in more than one piece", emptyMap<String, Any>(), way.sent.filterValues { it.size > 1 })
        assertEquals("${way.told}: of another kind", emptySet<String>(), way.sent.keys - way.sent.of(kind).keys)
        // A workout is taken back with all of its parts.
        val parts = listOf(kind) + if (kind == "workout") listOf("speed", "cadence", "climb") else emptyList()
        assertEquals("${way.told}: of another kind", emptySet<String>(), way.takenBack.filterNotTo(HashSet()) { name -> parts.any { mapOf(name to 0).of(it).isNotEmpty() } })

        assertEquals("${way.told}", mapOf(kind to there.size), export.typeStatuses().filter { it.key != "route" && it.lastCount != null }.associate { it.key to it.lastCount })
        assertEquals("${way.told}: the others are still to go", List(2) { HealthConnectExport.Status() }, listOf(export, opened()).map { it.status.value })
        assertEquals("${way.told}", if (kind == "workout") life.theirRuns.toSet() else emptySet<Long>(), export.leftOut)
    }

    /** As the page of the night does it. The nights are of any time, most of them from before what the usual export goes back to. */
    @Test
    fun `wherever it stops, each night is there in the end as the user left it`() = drawn { seed, random, life ->
        val way = Stumbling(random, "life $seed:")
        assertTrue(export.exportAll().startsWith("Exported"))
        // All of it may be on its way again meanwhile.
        if (random.nextBoolean()) export.askForHistory()
        repeat(15) {
            val start = life.nights.random(random)
            val end = start + 7 * 3_600
            val what = random.nextInt(5)
            val times = if (what > 0) start + 300 * random.nextInt(-30, 30) to end + 300 * random.nextInt(-30, 30) else start to end
            fun correct() {
                if (what < 2) {
                    way.told.append(" [${life.nights.indexOf(start)}: ${(times.first - start) / 60}, ${(times.second - end) / 60}]")
                    assertTrue(SleepAdjustmentsStore.save(app, start, end, times.first, times.second))
                } else {
                    val kind = listOf(null, SleepMarks.Kind.HIDDEN, SleepMarks.Kind.NAP)[what - 2]
                    way.told.append(" [${life.nights.indexOf(start)}: $kind]")
                    SleepMarksStore.set(app, start, end, kind)
                }
                store.queueDayExport(start)
            }
            if (random.nextBoolean()) correct() else way.once(most = 30, meanwhile = ::correct) {
                if (random.nextBoolean()) export.sendHistory() else export.exportAutomatically(hasPending = false)
            }
        }
        way.goOn(most = 60)
        var tries = 0
        while (export.exportAutomatically(hasPending = false) != HealthConnectExport.AutomaticResult.SKIPPED) assertTrue("${way.told} goes on for ever", tries++ < 5)
        assertSame("${way.told}", life.allAtOnce(), connect.told())
    }

    /** The month that the first one sends goes in pieces too, and a night can begin in one and end in the next. */
    @Test
    fun `the usual export tells how many went as they are, each of them once`() = runBlocking {
        val now = hour + 12 * 3_600
        val nights = List(28) { now - (it + 1) * 86_400L - 3 * 3_600 }.onEach(::slept)
        nights.forEach { store.putSummary(DailySummary(Math.floorDiv(it - 10_800, 86_400L) * 86_400 + 10_800, -10_800, restingHr = 52), it) }
        val sent = ArrayList<String>()
        connect.onCall = { sent += it.sends }
        export.export()
        assertEquals("sent twice", emptyList<String>(), sent.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.toList())
        assertEquals(nights(nights), nightsThere())
        assertEquals(List(3) { 28 }, listOf("sleep", "breathing", "resting HR").map(::counted))
    }

    /** Each piece is two weeks from the hour of the first run on. */
    @Test
    fun `what begins just as a piece does, and what runs over from the one before, goes once`() = runBlocking {
        val runs = listOf(ago(60), ago(46), ago(32) - 900).onEach(::ran)
        val nights = listOf(ago(46) - 3_600, ago(32)).onEach(::slept)
        val sent = ArrayList<String>()
        connect.onCall = { sent += it.sends }
        export.askForHistory()
        goOn()
        assertEquals(workouts(runs) to nights(nights), workoutsThere() to nightsThere())
        assertEquals(nights.toSet(), breathingThere().keys)
        assertEquals("sent twice", emptyList<String>(), sent.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.toList())
    }

    /** The steps and how fast they came share a permission, and the turns of the pedals go by that of the workouts. */
    @Test
    fun `steps, cadence and workouts go each on its own, and take back nothing of one another`() = runBlocking {
        val (run, walk, ride) = listOf(60, 50, 40).map(::ago)
        ran(run)
        rode(ride)
        listOf(run, ride).forEach(::read)
        walked(walk)
        val names = mapOf("cadence" to setOf("cadence-$run", "pedals-$ride"), "steps" to setOf("steps-$walk"), "workout" to setOf("workout-$run", "workout-$ride"))
        val there = HashSet<String>()
        (names.keys + names.keys).forEach { kind ->
            assertTrue(export.exportOnly(kind))
            there += names.getValue(kind)
            assertEquals(kind, there, connect.told().keys)
        }
    }

    @Test
    fun `the workouts alone take back all that went of one that another app has by now, or that the band sent again`() = runBlocking {
        val (theirs, before, mine) = listOf(90, 60, 30).map(::ago).onEach {
            ran(it, vo2 = 44)
            read(it)
        }
        export.exportAll()
        val parts = setOf("workout", "speed", "cadence", "climb", "vo2")
        suspend fun there() = listOf(theirs, before, mine).map { start -> connect.told().keys.filter { it.endsWith("-$start") }.map { it.substringBefore('-') }.toSet().intersect(parts) }
        assertEquals(List(3) { parts }, there())
        anotherAppHas(theirs)
        store.deleteWorkoutsRange(before, before)
        ran(before + 40)
        // By the workout that is still there the next export finds what else is left of it.
        assertTrue(export.exportOnly("cadence"))
        assertEquals(listOf(parts - "cadence", parts, parts), there())
        assertTrue(export.exportOnly("workout"))
        assertEquals("only the band has the VO2 max", listOf(setOf("vo2"), emptySet(), parts), there())
        assertEquals(workouts(listOf(before + 40, mine)), workoutsThere())
    }

    @Test
    fun `one kind that may no longer go isn't waited for, but not hearing what may is no reason to give it up`() = runBlocking {
        val ends = ArrayList<HealthConnectExport.History>()
        val listening = launch(start = CoroutineStart.UNDISPATCHED) { export.historySent.collect { ends += it } }
        val starts = listOf(90, 60, 30).map(::ago).onEach(::ran)
        export.askForHistory("workout")
        goOnUntil { workoutsThere().size == 1 }
        val before = export.history.value!!
        connect.permissions.overrides.getGrantedPermissions = Stub { throw IllegalStateException("busy") }
        assertTrue(!export.sendHistory())
        assertEquals(before.copy(failed = true), opened().history.value)
        connect.permissions.overrides.getGrantedPermissions = null
        goOnUntil { workoutsThere().size == 2 }
        connect.permissions.replaceGrantedPermissions(HealthConnectExport.PERMISSIONS - HealthPermission.getWritePermission(ExerciseSessionRecord::class))
        assertTrue(export.sendHistory())
        assertNull(opened().history.value)
        yield()
        assertEquals(workouts(starts.take(2)), workoutsThere())
        assertEquals("told that they all went", emptyList<Any>(), ends)
        listening.cancel()
    }

    @Test
    fun `planned workouts go alone too`() = runBlocking {
        ran(ago(3))
        WellbeingStore.save(app, Wellbeing.Breathing(ago(3), 180, "box", null, null, null, null))
        TrainingPlanStore.save(app, listOf(TrainingPlan.Session("p", LocalDate.now().toEpochDay() + 3, 420, 1, 30, null)))
        val sent = ArrayList<String>()
        connect.onCall = { sent += it.sends }
        connect.fake.overrides.insertRecords = Stub { InsertRecordsResponse(it.map { "hc" }) }
        assertTrue(export.exportOnly("planned"))
        assertEquals(listOf("health-traxk-plan-p"), sent)
        assertEquals(1, counted("planned"))
    }

    @Test
    fun `the kinds are those that the page has a button for`() {
        // Google's fake can't hold planned workouts.
        assertEquals(HealthConnectExport.METRIC_SPECS.map { it.key } - "route" - "planned", NAMES.keys.toList())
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
        assertEquals("a later export can come back to that night", setOf("${nights[1]}"), prefs.getStringSet("skipped_nights", emptySet()))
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
        val ends = ArrayList<HealthConnectExport.History>()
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
        assertEquals(emptyList<Any>(), ends)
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
    fun `the breathing of a night that never went doesn't go because the steps are on their way`() = runBlocking {
        val nights = listOf(120, 1).map(::ago).onEach(::slept)
        walked(ago(60))
        export.askForHistory("steps")
        goOnUntil { connect.there<StepsRecord>().isNotEmpty() }
        assertNotNull(export.history.value)
        export.export()
        assertEquals(nights.drop(1).toSet(), breathingThere().keys)
    }

    @Test
    fun `no night is left out of what is on its way for having to be worked out again`() = runBlocking {
        for (start in listOf(120, 60).map(::ago)) nightFile(start) { 14.0 }.let { store.putRaw(it); HealthIngest(store).ingest(it) }
        val right = store.hrv(0, Long.MAX_VALUE).associate { "health-traxk-hrv-${it.start}" to it.rmssd }
        assertEquals(2, right.size)
        store.writableDatabase.execSQL("UPDATE hrv SET account = NULL, rmssd = 52")
        export.askForHistory()
        goOn()
        assertEquals(right, connect.there<HeartRateVariabilityRmssdRecord>().associate { it.metadata.clientRecordId to it.heartRateVariabilityMillis })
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

        TYPES.forEach { connect.fake.deleteRecords(it, TimeRangeFilter.after(Instant.EPOCH)) }
        assertEquals(emptyMap<String, String>(), connect.told())
        export.askForHistory()
        goOn()
        assertSame("again", all, connect.told())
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
        val ends = ArrayList<HealthConnectExport.History>()
        val listening = launch(start = CoroutineStart.UNDISPATCHED) { export.historySent.collect { ends += it } }
        export.askForHistory()
        goOn()
        assertEquals("Nothing to export", export.status.value.lastResult)
        yield()
        ran(ago(60))
        export.askForHistory()
        goOn()
        yield()
        assertEquals(listOf(emptyMap(), mapOf("distance" to 2, "workout" to 1, "climb" to 1)), ends.map { it.sent })
        assertEquals("Exported 2 distance, 1 workout, 1 climb", export.status.value.lastResult)
        assertEquals(export.status.value, opened().status.value)
        assertTrue(export.exportOnly("climb"))
        yield()
        assertEquals("climb" to mapOf("climb" to 1), ends.last().let { it.only to it.sent })
        assertEquals(3, ends.size)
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
        listOf(
            "", "{", "{}", "[]", "{\"from\":1,\"to\":2,\"sent\":[],\"failed\":false}", "{\"from\":1,\"to\":2,\"sent\":{},\"failed\":false,\"only\":\"gravity\"}",
        ).forEach {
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
        /** One for each kind, and some more. */
        const val LIVES = 24
        const val STRENGTH_TRAINING = 308
        const val FAR = 4_102_444_800L

        val TYPES: List<KClass<out Record>> = listOf(
            StepsRecord::class, DistanceRecord::class, ActiveCaloriesBurnedRecord::class, HeartRateRecord::class, RestingHeartRateRecord::class, OxygenSaturationRecord::class,
            SleepSessionRecord::class, ExerciseSessionRecord::class, Vo2MaxRecord::class, HeartRateVariabilityRmssdRecord::class, SpeedRecord::class, StepsCadenceRecord::class,
            CyclingPedalingCadenceRecord::class, ElevationGainedRecord::class, RespiratoryRateRecord::class, ActivityIntensityRecord::class, MindfulnessSessionRecord::class,
            WeightRecord::class, HeightRecord::class, BodyFatRecord::class, BasalMetabolicRateRecord::class, BloodPressureRecord::class,
        )

        /** What the names of the records of each kind begin with. */
        val NAMES: Map<String, Set<String>> = mapOf(
            "steps" to setOf("steps"), "distance" to setOf("dist"), "active kcal" to setOf("kcal"), "heart rate" to setOf("hr", "hrm"), "resting HR" to setOf("rhr"),
            "SpO2" to setOf("spo2", "spo2m"), "sleep" to setOf("sleep"), "workout" to setOf("workout", "strength"), "VO₂ max" to setOf("vo2"), "HRV" to setOf("hrv"),
            "speed" to setOf("speed"), "cadence" to setOf("cadence", "pedals"), "climb" to setOf("climb"), "breathing" to setOf("breathing"), "intensity" to setOf("intensity"),
            "mindfulness" to setOf("breath"), "weight" to setOf("weight"), "height" to setOf("height"), "body_fat" to setOf("body_fat"), "bmr" to setOf("bmr"),
            "pressure" to setOf("pressure"),
        )
    }
}
