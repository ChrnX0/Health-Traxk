package club.touchtech.openmemeband.health

import android.content.Context
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ActivityIntensityRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PlannedExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.testing.stubs.Stub
import androidx.health.connect.client.units.Energy
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.TrainingPlan
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the app sends to a made-up Health Connect, what it takes back, and what it leaves alone. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthConnectWriteTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore
    private val connect = FakeHealthConnect()
    private lateinit var export: HealthConnectExport

    /** On the hour, a few hours ago. */
    private val hour = (System.currentTimeMillis() / 1000 - 6 * 3600).let { it - it % 3600 }

    @Before
    fun open() {
        app.deleteDatabase("health.db")
        app.getSharedPreferences("health_connect", Context.MODE_PRIVATE).edit().clear().commit()
        StrengthLogStore.sessions(app).forEach { StrengthLogStore.delete(app, it.id) }
        TrainingPlanStore.sessions(app).forEach { TrainingPlanStore.delete(app, it.id) }
        WellbeingStore.breathing(app).forEach { WellbeingStore.deleteBreathing(app, it.start) }
        FeltEffortStore.deleteRange(app, 0, Long.MAX_VALUE)
        store = HealthStore(app)
        export = HealthConnectExport(app, store, connect) { 180 }.apply { enabled = true }
    }

    @After
    fun close() = store.close()

    private fun workout(start: Long, end: Long = start + 1_800, sport: Int = 1, distance: Int? = 5_010) = HealthStore.Workout(
        start = start, end = end, tz = -10_800, sport = sport, fileSubtype = 22, durationS = (end - start).toInt(), distanceM = distance, kcal = 301,
        avgHr = 141, maxHr = 172, minHr = 91, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null,
    )

    private fun walk(steps: Int, minutes: Int = 10, code: Int? = null) =
        store.putMinutes(-10_800, List(minutes) { MinuteSample(hour + it * 60L, steps = steps, heartRate = 100, intensity = code) })

    private fun ids(records: List<Record>) = records.mapNotNull { it.metadata.clientRecordId?.removePrefix("health-traxk-") }.toSet()

    @Test
    fun `active minutes are sent once, changed when they change and taken back when they go`() = runBlocking {
        walk(110)
        assertTrue(export.export().contains("intensity"))
        val sent = connect.there<ActivityIntensityRecord>().single()
        assertEquals(ActivityIntensityRecord.ACTIVITY_INTENSITY_TYPE_MODERATE, sent.activityIntensityType)
        assertEquals(hour, sent.startTime.epochSecond)
        assertEquals(hour + 600, sent.endTime.epochSecond)
        val again = export.export()
        assertTrue(again, "intensity" !in again)

        walk(140)
        export.export()
        assertEquals(ActivityIntensityRecord.ACTIVITY_INTENSITY_TYPE_VIGOROUS, connect.there<ActivityIntensityRecord>().single().activityIntensityType)

        // What the band itself says of those minutes comes later: it found no effort in them.
        walk(140, code = 7)
        export.export()
        assertTrue(connect.there<ActivityIntensityRecord>().isEmpty())
        assertTrue("steps stay", connect.there<StepsRecord>().isNotEmpty())
    }

    private suspend fun activeStretches() = connect.there<ActivityIntensityRecord>().map { Triple(it.startTime.epochSecond, it.endTime.epochSecond, it.activityIntensityType) }.sortedBy { it.first }

    @Test
    fun `active minutes are the ones the band measured, whatever the steps say`() = runBlocking {
        fun coded(start: Long, vararg codes: Int) = store.putMinutes(-10_800, codes.mapIndexed { i, code -> MinuteSample(start + i * 60L, steps = 140, heartRate = 100, intensity = code) })
        coded(hour, 3, 3, 7)
        coded(hour + 3_600, 7, 3, 4, 7)
        store.putWorkout(workout(hour + 3_600, hour + 3_720), "band")
        export.export()
        assertEquals(
            "in a workout each code tells of the minute before",
            listOf(
                Triple(hour, hour + 120, ActivityIntensityRecord.ACTIVITY_INTENSITY_TYPE_MODERATE),
                Triple(hour + 3_600, hour + 3_660, ActivityIntensityRecord.ACTIVITY_INTENSITY_TYPE_MODERATE),
                Triple(hour + 3_660, hour + 3_720, ActivityIntensityRecord.ACTIVITY_INTENSITY_TYPE_VIGOROUS),
            ),
            activeStretches(),
        )
    }

    @Test
    fun `a workout across two parts of a long export has each of its minutes once`() = runBlocking {
        // Nothing yet, so the one check of what earlier versions sent is over and can't put anything right here.
        export.export()
        // A full export goes back thirty days, fourteen at a time.
        val now = System.currentTimeMillis() / 1000
        val first = (now - 30 * 86_400).let { it - it % 3_600 }
        val across = first + 14 * 86_400
        val ending = first + 28 * 86_400
        fun trained(start: Long, end: Long) {
            store.putWorkout(workout(start, end), "band $start")
            store.putMinutes(-10_800, (start + 60..end step 60).map { MinuteSample(it, steps = 0, heartRate = 130, intensity = 3) })
        }
        trained(across - 180, across + 120)
        trained(ending - 180, ending)
        export.export(full = true)
        val moderate = ActivityIntensityRecord.ACTIVITY_INTENSITY_TYPE_MODERATE
        assertEquals(
            listOf(Triple(across - 180, across, moderate), Triple(across, across + 120, moderate), Triple(ending - 180, ending, moderate)),
            activeStretches(),
        )
    }

    @Test
    fun `a file that arrives late leaves the walk right after its days whole`() = runBlocking {
        val day = (hour / 86_400 - 10) * 86_400
        val next = day + 2 * 86_400
        store.putMinutes(-10_800, List(5) { MinuteSample(next + it * 60L, steps = 110, intensity = 3) })
        export.export()
        val walk = listOf(Triple(next, next + 300, ActivityIntensityRecord.ACTIVITY_INTENSITY_TYPE_MODERATE))
        assertEquals(walk, activeStretches())
        store.markParsed(ActivityFileId(day + 3 * 3_600, -12, 4, 0, 0, 0), ok = true, note = null)
        export.export()
        assertEquals(walk, activeStretches())
    }

    @Test
    fun `active minutes sent by earlier versions are held once against what the band measured`() = runBlocking {
        val old = hour - 20 * 86_400
        fun walked(band: (Int) -> Int?) = store.putMinutes(-10_800, List(5) { MinuteSample(old + it * 60L, steps = 110, intensity = band(it)) })
        walked { null }
        export.export()
        val before = activeStretches()
        assertEquals(listOf(Triple(old, old + 300, ActivityIntensityRecord.ACTIVITY_INTENSITY_TYPE_MODERATE)), before)

        walked { if (it == 4) 4 else 7 }
        export.export()
        assertEquals("the export doesn't go that far back", before, activeStretches())
        app.getSharedPreferences("health_connect", Context.MODE_PRIVATE).edit().remove("intensity_checked").commit()
        export.export()
        assertEquals(listOf(Triple(old + 240, old + 300, ActivityIntensityRecord.ACTIVITY_INTENSITY_TYPE_VIGOROUS)), activeStretches())
    }

    @Test
    fun `both days' resting rate is sent when a trip makes two days begin on one UTC date`() = runBlocking {
        val utcDay = hour - hour % 86_400 - 86_400
        store.putMinutes(-10_800, listOf(MinuteSample(utcDay, heartRate = 60)))
        store.putSummary(DailySummary(utcDay + 3 * 3_600, -10_800, restingHr = 53), utcDay + 80_000) // midnight in São Paulo
        store.putSummary(DailySummary(utcDay + 15 * 3_600, 32_400, restingHr = 57), utcDay + 90_000) // the next midnight, in Tokyo
        export.export()
        assertEquals(listOf(53L, 57L), connect.there<RestingHeartRateRecord>().map { it.beatsPerMinute }.sorted())
    }

    @Test
    fun `one impossible reading, or one record refused, doesn't hold back the rest`() = runBlocking {
        walk(110)
        store.putMinutes(-10_800, listOf(MinuteSample(hour + 300, heartRate = 400, spo2 = 130)))
        connect.fake.overrides.insertRecords = Stub { handed ->
            val records = handed.map { it as Record }
            sentIds += ids(records)
            if (records.any { it is StepsRecord }) throw IllegalArgumentException("refused")
            taken += records
            InsertRecordsResponse(records.map { "hc" })
        }
        assertTrue(export.export().startsWith("Exported"))
        assertTrue("steps-$hour" in sentIds)
        assertEquals(List(9) { 100L }, taken.filterIsInstance<HeartRateRecord>().single().samples.map { it.beatsPerMinute })
        assertTrue(taken.none { it is StepsRecord || it is OxygenSaturationRecord })
    }

    private val sentIds = HashSet<String>()
    private val taken = ArrayList<Record>()

    @Test
    fun `guided breathing is sent and taken back with its deletion`() = runBlocking {
        WellbeingStore.save(app, Wellbeing.Breathing(hour, 180, "box", null, null, null, null))
        export.export()
        val sent = connect.there<MindfulnessSessionRecord>().single()
        assertEquals(MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_BREATHING, sent.mindfulnessSessionType)
        assertEquals(180, sent.endTime.epochSecond - sent.startTime.epochSecond)
        WellbeingStore.deleteBreathing(app, hour)
        export.export()
        assertTrue(connect.there<MindfulnessSessionRecord>().isEmpty())
    }

    @Test
    fun `a plan needs a length, keeps its note here and is tied to the workout that fulfils it`() = runBlocking {
        val at = Instant.ofEpochSecond(hour).atZone(ZoneId.systemDefault())
        val plan = TrainingPlan.Session("p", at.toLocalDate().toEpochDay(), at.hour * 60 + at.minute, 1, 30, null, note = "knee hurts")
        TrainingPlanStore.save(app, listOf(plan, plan.copy(id = "open", minutes = null, day = plan.day + 3)))
        store.putWorkout(workout(hour), null)
        // Google's fake can't hold planned sessions, so this looks at what is handed over instead.
        val sent = ArrayList<Record>()
        connect.fake.overrides.insertRecords = Stub { handed ->
            val records = handed.map { it as Record }
            sent.addAll(records)
            InsertRecordsResponse(records.map { "hc-${it.metadata.clientRecordId}" })
        }
        export.export()
        val planned = sent.filterIsInstance<PlannedExerciseSessionRecord>().single()
        assertEquals("health-traxk-plan-p", planned.metadata.clientRecordId)
        assertNull(planned.notes)
        assertEquals(1_800, planned.endTime.epochSecond - planned.startTime.epochSecond)
        assertEquals("hc-health-traxk-plan-p", sent.filterIsInstance<ExerciseSessionRecord>().single().plannedExerciseSessionId)

        sent.clear()
        TrainingPlanStore.delete(app, "p")
        export.export()
        assertTrue(sent.none { it is PlannedExerciseSessionRecord })
        assertNull(sent.filterIsInstance<ExerciseSessionRecord>().single().plannedExerciseSessionId)
        assertTrue(store.sent("planned", 0, Long.MAX_VALUE).isEmpty())
    }

    @Test
    fun `sets go inside the workout, even one the export no longer goes back to`() = runBlocking {
        val old = hour - 20 * 86_400L
        store.putWorkout(workout(old, sport = 1, distance = null), null)
        export.export()
        assertTrue(connect.there<ExerciseSessionRecord>().single().segments.isEmpty())
        val sets = listOf(StrengthLog.Entry(10, 60.0, old + 300), StrengthLog.Entry(8, 65.0, old + 600))
        StrengthLogStore.change(app, old) { it.copy(exercises = listOf(StrengthLog.Exercise("Supino reto", sets))) }
        export.export()
        val segments = connect.there<ExerciseSessionRecord>().single().segments
        // Health Connect takes only the segments that suit the sport.
        val fits = ExerciseSegment.isSegmentTypeCompatibleWithSessionType(
            ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS, connect.there<ExerciseSessionRecord>().single().exerciseType,
        )
        assertEquals(if (fits) listOf(10, 8) else emptyList(), segments.map { it.repetitions })
    }

    /** How hard Health Connect has it that the only workout there was. */
    private suspend fun effortThere() = connect.onlyWorkout().rateOfPerceivedExertion

    /** The loads that Health Connect has of the sets of the only workout there. */
    private suspend fun loadsThere() = connect.onlyWorkout().segments.map { it.weight?.inKilograms }

    @Test
    fun `the number a workout was given goes inside it, even in one the export no longer goes back to`() = runBlocking {
        val old = hour - 20 * 86_400L
        store.putWorkout(workout(old), null)
        export.export()
        assertNull(effortThere())
        // Given, changed to that of a rest, which is a number too, and taken back.
        listOf(7, 0, null).forEach { rating ->
            FeltEffortStore.rate(app, workout(old).span, rating)
            export.export()
            assertEquals(rating?.toFloat(), effortThere())
        }
    }

    @Test
    fun `an older Health Connect gets the number once it takes one`() = runBlocking {
        connect.missing = setOf(HealthConnectFeatures.FEATURE_EXERCISE_SESSION_IMPROVEMENTS)
        val old = hour - 20 * 86_400L
        store.putWorkout(workout(old), null)
        FeltEffortStore.rate(app, workout(old).span, 7)
        export.export()
        // It lets the number go without a word: the app must not have it as sent.
        assertNull(effortThere())
        connect.missing = emptySet()
        export.export()
        assertEquals(7f, effortThere())
    }

    /** Sends what there is while this phone's Health Connect takes no load of a set, and again once it does. */
    private suspend fun loadsLater() {
        connect.missing = setOf(HealthConnectFeatures.FEATURE_EXERCISE_SESSION_IMPROVEMENTS)
        export.export()
        assertEquals(listOf(null, null), loadsThere())
        connect.missing = emptySet()
        export.export()
        assertEquals(listOf(60.0, 65.0), loadsThere())
    }

    @Test
    fun `an older Health Connect gets the loads inside a workout once it takes them`() = runBlocking {
        val old = hour - 20 * 86_400L
        store.putWorkout(workout(old, sport = 308, distance = null), null)
        lift(old)
        loadsLater()
    }

    @Test
    fun `an older Health Connect gets the loads of a session only the phone knows once it takes them`() = runBlocking {
        lift(hour)
        loadsLater()
    }

    @Test
    fun `the number goes along when the band's own record takes the place of the phone's`() = runBlocking {
        store.putPhoneWorkout(workout(hour))
        FeltEffortStore.rate(app, workout(hour).span, 8)
        export.export()
        val file = ActivityFileId(hour + 40, -12, 4, 1, 1, 1)
        store.putBandWorkout(workout(hour + 40), file.key())
        store.markParsed(file, ok = true, note = null)
        export.export()
        assertEquals(setOf("workout-${hour + 40}"), workoutsThere())
        assertEquals(8f, effortThere())
    }

    @Test
    fun `a strength session only the phone knows is sent, and the band's own takes its place`() = runBlocking {
        val sets = listOf(StrengthLog.Entry(10, 60.0, hour + 300), StrengthLog.Entry(8, 65.0, hour + 600))
        StrengthLogStore.change(app, hour) { it.copy(exercises = listOf(StrengthLog.Exercise("Supino reto", sets))) }
        export.export()
        val alone = connect.there<ExerciseSessionRecord>().single()
        assertEquals(listOf(10, 8), alone.segments.map { it.repetitions })
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS, alone.segments.first().segmentType)
        store.putWorkout(workout(hour, sport = 1), null)
        export.export()
        assertEquals(setOf("workout-$hour"), ids(connect.there<ExerciseSessionRecord>()))
    }

    @Test
    fun `a workout and a night another app already has aren't sent again`() = runBlocking {
        val zone = ZoneOffset.ofHours(-3)
        val night = hour - 12 * 3600
        store.putWorkout(workout(hour), null)
        store.putSleep(HealthStore.Sleep(night, night + 8 * 3600, -10_800, 61, 302, 93, 14, 77, 55, 96, false, 3), emptyList(), "f")
        fun at(s: Long) = Instant.ofEpochSecond(s)
        connect.from("com.other") {
            insertRecords(
                listOf(
                    ExerciseSessionRecord(at(hour + 20), zone, at(hour + 1_790), zone, Metadata.manualEntry("w", 1), ExerciseSessionRecord.EXERCISE_TYPE_RUNNING),
                    SleepSessionRecord(at(night + 300), zone, at(night + 8 * 3600), zone, Metadata.manualEntry("n", 1)),
                ),
            )
        }
        export.export()
        assertTrue(connect.there<ExerciseSessionRecord>().isEmpty())
        assertTrue(connect.there<SleepSessionRecord>().isEmpty())
        assertEquals(setOf(hour), export.leftOut)
        export.skipShared = false
        export.export()
        assertEquals(1, connect.there<ExerciseSessionRecord>().size)
        assertEquals(1, connect.there<SleepSessionRecord>().size)
        // The night was here first now, so the other app's copy doesn't take it away.
        export.skipShared = true
        export.export()
        assertEquals(1, connect.there<SleepSessionRecord>().size)
    }

    @Test
    fun `what another app has stays out when it can't be looked at any more, as with the app closed`() = runBlocking {
        val night = hour - 12 * 3600
        val later = hour + 2 * 3600
        store.putWorkout(workout(hour), null)
        store.putSleep(night(night, night + 8 * 3600), emptyList(), "f")
        ranWithAnotherApp(hour)
        connect.from("com.other") {
            insertRecords(listOf(SleepSessionRecord(Instant.ofEpochSecond(night + 300), ZoneOffset.UTC, Instant.ofEpochSecond(night + 8 * 3600), ZoneOffset.UTC, Metadata.manualEntry("n", 1))))
        }
        export.export()
        connect.closed = true
        store.putWorkout(workout(later), null)
        export.export()
        assertEquals("nobody could say whether another app has the new one", setOf("workout-$later"), workoutsThere())
        assertEquals(emptySet<String>(), ids(connect.there<SleepSessionRecord>()))
        assertEquals(setOf(hour), export.leftOut)
        // The other app takes both back, and once it can be looked at they go.
        connect.takenBackBy<ExerciseSessionRecord>("com.other")
        connect.takenBackBy<SleepSessionRecord>("com.other")
        connect.closed = false
        export.export()
        assertEquals(setOf("workout-$hour", "workout-$later"), workoutsThere())
        assertEquals(setOf("sleep-$night"), ids(connect.there<SleepSessionRecord>()))
        // From then on they are this app's, which corrects them without looking.
        connect.closed = true
        store.putSleep(night(night, night + 7 * 3600), emptyList(), "f")
        export.export()
        assertEquals(night + 7 * 3600, connect.there<SleepSessionRecord>().single().endTime.epochSecond)
    }

    /** Notes two sets, the last one [length] seconds after the session began. */
    private fun lift(start: Long, reps: Int = 10, length: Long = 600) = StrengthLogStore.change(app, start) {
        val sets = listOf(StrengthLog.Entry(reps, 60.0, start + length / 2), StrengthLog.Entry(8, 65.0, start + length))
        it.copy(exercises = listOf(StrengthLog.Exercise("Supino reto", sets)))
    }

    /** Another app has a strength session too, [length] seconds long. */
    private suspend fun othersLift(start: Long, length: Long = 570) = connect.from("com.other") {
        insertRecords(
            listOf(
                ExerciseSessionRecord(
                    Instant.ofEpochSecond(start + 20), ZoneOffset.UTC, Instant.ofEpochSecond(start + 20 + length), ZoneOffset.UTC, Metadata.manualEntry("lift-$start", 1),
                    ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
                ),
            ),
        )
    }

    private suspend fun lifts() = ids(connect.there<ExerciseSessionRecord>())

    /** A set that the wrist sends late takes the start of its session back, and one session can be made of two. */
    @Test
    fun `a strength session that begins earlier than thought, or was joined with another, is there once`() = runBlocking {
        lift(hour)
        lift(hour + 3_600)
        export.export()
        assertEquals(setOf("strength-$hour", "strength-${hour + 3_600}"), lifts())
        StrengthLogStore.change(app, { StrengthLog.ofWrist(it, hour - 900, hour - 600) }) {
            StrengthLog.add(it, "Remada", StrengthLog.Entry(12, 40.0, hour - 600, wrist = true))
        }
        export.export()
        assertEquals(setOf("strength-${hour - 900}", "strength-${hour + 3_600}"), lifts())
        StrengthLogStore.join(app, hour + 3_600, hour)
        export.export()
        assertEquals(setOf("strength-${hour - 900}"), lifts())
        val one = connect.there<ExerciseSessionRecord>().single()
        assertEquals(listOf(12, 10, 8, 10, 8), one.segments.map { it.repetitions })
        assertEquals(hour - 900 to hour + 4_200, one.startTime.epochSecond to one.endTime.epochSecond)
    }

    @Test
    fun `an old strength session another app has stays out until everything is sent again`() = runBlocking {
        val shared = hour - 200 * 86_400L
        val own = shared + 86_400
        lift(shared)
        lift(own)
        othersLift(shared)
        repeat(2) {
            export.export()
            assertEquals(setOf("strength-$own"), lifts())
        }
        export.skipShared = false
        export.export()
        assertEquals("no longer held back", setOf("strength-$shared", "strength-$own"), lifts())
        export.skipShared = true
        export.export()
        assertEquals("held back again", setOf("strength-$own"), lifts())
        connect.takenBackBy<ExerciseSessionRecord>("com.other")
        export.export()
        assertEquals("not asked again", setOf("strength-$own"), lifts())
        export.export(full = true)
        assertEquals("the other app's is gone", setOf("strength-$shared", "strength-$own"), lifts())
    }

    @Test
    fun `a strength session is taken back when another app writes it later, and when corrected it is the same as theirs`() = runBlocking {
        val old = hour - 200 * 86_400L
        lift(hour)
        lift(old)
        othersLift(old, length = 3_500)
        export.export()
        assertEquals("ten minutes aren't their hour", setOf("strength-$old", "strength-$hour"), lifts())
        othersLift(hour)
        export.export()
        assertEquals(setOf("strength-$old"), lifts())
        lift(old, reps = 12, length = 3_000)
        export.export()
        assertEquals(emptySet<String>(), lifts())
    }

    @Test
    fun `a strength session sent while the others' couldn't be read is held against them later`() = runBlocking {
        val old = hour - 200 * 86_400L
        lift(old)
        othersLift(old)
        connect.fake.overrides.readRecords = Stub { request -> if (request?.recordType == ExerciseSessionRecord::class) error("busy") else null }
        export.export()
        connect.fake.overrides.readRecords = null
        assertEquals(setOf("strength-$old"), lifts())
        export.export()
        assertEquals(emptySet<String>(), lifts())
    }

    @Test
    fun `a strength session another app has stays out with the app closed too, and the whole history waits for it to open`() = runBlocking {
        lift(hour)
        othersLift(hour)
        export.export()
        connect.closed = true
        export.export()
        assertEquals(emptySet<String>(), lifts())
        export.askForHistory()
        assertFalse(export.sendHistory())
        assertEquals(emptySet<String>(), lifts())
    }

    @Test
    fun `on a new phone a strength session goes, though another app had it on the old one`() = runBlocking {
        val old = hour - 200 * 86_400L
        lift(old)
        othersLift(old)
        export.export()
        assertEquals(emptySet<String>(), lifts())
        connect.takenBackBy<ExerciseSessionRecord>("com.other")
        connect.installation = "new phone"
        HealthConnectExport(app, store, connect) { 180 }.export()
        assertEquals(setOf("strength-$old"), lifts())
    }

    private fun night(start: Long, end: Long, source: Int = 8) = HealthStore.Sleep(start, end, -10_800, 61, 302, 93, 14, 77, 55, 96, false, source)

    @Test
    fun `a night the band sends again with another start is there once, with its figures`() = runBlocking {
        val start = hour - 12 * 3600
        val end = start + 8 * 3600
        fun record(from: Long) {
            store.putSleep(night(from, end), emptyList(), "f")
            store.putHrv(HealthStore.Hrv(from, end, -10_800, 40.0, 5, 5), "f")
            store.putBreaths(from, end, -10_800, 14.5)
        }
        record(start)
        export.export()
        record(start + 300)
        export.export()
        assertEquals(setOf("sleep-${start + 300}"), ids(connect.there<SleepSessionRecord>()))
        assertEquals(setOf("hrv-${start + 300}"), ids(connect.there<HeartRateVariabilityRmssdRecord>()))
        assertEquals(setOf("breathing-${start + 300}"), ids(connect.there<RespiratoryRateRecord>()))
    }

    @Test
    fun `what earlier versions sent as breathing is taken back once, and the right numbers take its place`() = runBlocking {
        val length = 4 * 3600L
        val last = hour - 2 * 3600 - length
        val gone = last - 86_400
        val old = last - 200 * 86_400
        fun sentBefore(start: Long, name: String = "health-traxk-breathing-$start") =
            RespiratoryRateRecord(Instant.ofEpochSecond(start + length), ZoneOffset.ofHours(-3), 15.3, Metadata.manualEntry(name, 1))
        connect.fake.insertRecords(listOf(gone, old, last).map { sentBefore(it) })
        connect.from("com.other") { insertRecords(listOf(sentBefore(gone, "of another"))) }
        for (start in listOf(gone, old, last)) store.putSleep(night(start, start + length), emptyList(), "f$start")
        for (start in listOf(old, last)) store.putBreaths(start, start + length, -10_800, 14.0, "f$start")
        suspend fun there() = connect.there<RespiratoryRateRecord>().associate { it.metadata.clientRecordId!!.removePrefix("health-traxk-breathing-").toLong() to it.rate }

        connect.fake.overrides.deleteRecords = Stub { throw IllegalStateException("busy") }
        assertTrue(export.export().startsWith("Exported"))
        assertEquals("nothing could be taken back yet", setOf(gone, old, last), there().keys)
        connect.fake.overrides.deleteRecords = null
        export.export()
        assertEquals("the files of the night that is gone tell no breathing", mapOf(old to 14.0, last to 14.0), there())
        assertEquals("another app's stays", listOf(15.3), connect.there<RespiratoryRateRecord>("com.other").map { it.rate })

        connect.fake.insertRecords(listOf(sentBefore(gone)))
        export.export()
        assertEquals("once is enough", setOf(gone, old, last), there().keys)
        connect.installation = "new phone"
        export.export()
        assertEquals("but for an app installed anew, which may have had a copy of an earlier version put back", mapOf(old to 14.0, last to 14.0), there())

        // The band sends the last night again, longer.
        store.putBreaths(last, last + length + 600, -10_800, 14.6, "f$last")
        export.export()
        assertEquals(mapOf(old to 14.0, last to 14.6), there())
    }

    @Test
    fun `the first export of all sends the breathing of no more nights than it sends the rest of`() = runBlocking {
        val length = 4 * 3600L
        val last = hour - 2 * 3600 - length
        for (start in listOf(last - 200 * 86_400, last)) {
            store.putSleep(night(start, start + length), emptyList(), "f$start")
            store.putBreaths(start, start + length, -10_800, 14.0, "f$start")
        }
        export.export()
        assertEquals(setOf("sleep-$last"), ids(connect.there<SleepSessionRecord>()))
        assertEquals(setOf("breathing-$last"), ids(connect.there<RespiratoryRateRecord>()))
    }

    private val fourHours = 4 * 3600L

    /** A night of four hours from [start] with a variability of [ms], or whose heart varied less than the band can tell. */
    private fun varied(start: Long, ms: Double?) {
        store.putSleep(night(start, start + fourHours), emptyList(), "f$start")
        store.putHrv(HealthStore.Hrv(start, start + fourHours, -10_800, ms, 48, 40), "f$start")
    }

    /** What a version that left the error of the band in it sent as the variability of the night that began at [start]. */
    private fun variabilityBefore(start: Long, name: String = "health-traxk-hrv-$start") =
        HeartRateVariabilityRmssdRecord(Instant.ofEpochSecond(start + fourHours), ZoneOffset.ofHours(-3), 52.0, Metadata.manualEntry(name, 1))

    private suspend fun variability() = connect.there<HeartRateVariabilityRmssdRecord>()
        .associate { it.metadata.clientRecordId!!.removePrefix("health-traxk-hrv-").toLong() to it.heartRateVariabilityMillis }

    @Test
    fun `the variability that earlier versions sent is put right once, however long ago the night`() = runBlocking {
        val last = hour - 2 * 3600 - fourHours
        val (unknown, imported, deleted, gone, steady) = listOf(500, 400, 300, 250, 200).map { last - it * 86_400L }
        val old = last - 100 * 86_400
        // More than Health Connect takes.
        val wide = last - 150 * 86_400
        listOf(deleted to 24.0, gone to 52.0, steady to null, wide to 230.0, old to 27.0, last to 31.0).forEach { (start, ms) -> varied(start, ms) }
        store.putSleep(night(imported, imported + fourHours, MiFitnessExport.SLEEP_SOURCE), emptyList(), HealthStore.IMPORT_FILE)
        // Nobody can work it out again without its file.
        store.writableDatabase.execSQL("UPDATE hrv SET account = NULL WHERE start = $gone")
        connect.fake.insertRecords(listOf(unknown, imported, gone, steady, wide, old, last).map { variabilityBefore(it) })
        connect.from("com.other") { insertRecords(listOf(variabilityBefore(old, "of another"))) }

        connect.onCall = { if ("health-traxk-hrv-$old" in it.sends) throw IllegalStateException("busy") }
        assertTrue(export.export().startsWith("Exported"))
        assertEquals("nothing of it could go yet", 52.0, variability()[old])
        connect.onCall = { if ("health-traxk-hrv-$steady" in it.takesBack) throw IllegalStateException("busy") }
        export.export()
        assertEquals("the one that can't go keeps no other back", listOf(27.0, 52.0), listOf(old, steady).map { variability()[it] })
        connect.onCall = {}
        export.export()
        val right = mapOf(unknown to 52.0, imported to 52.0, old to 27.0, last to 31.0)
        assertEquals("a night that the band told goes by what is told of it here, and only Health Connect has the others", right, variability())
        assertEquals("another app's stays", listOf(52.0), connect.there<HeartRateVariabilityRmssdRecord>("com.other").map { it.heartRateVariabilityMillis })

        connect.fake.insertRecords(listOf(variabilityBefore(steady)))
        export.export()
        assertEquals("once is enough", right + (steady to 52.0), variability())
        connect.installation = "new phone"
        export.export()
        assertEquals("but for an app installed anew, which may have had a copy of an earlier version put back", right, variability())
    }

    @Test
    fun `what goes has every night worked out again before`() = runBlocking {
        val file = nightFile(hour - 2 * 3600 - fourHours) { 14.0 }
        store.putRaw(file)
        HealthIngest(store).ingest(file)
        val right = store.hrv(0, Long.MAX_VALUE).single()
        store.writableDatabase.execSQL("UPDATE hrv SET account = NULL, rmssd = 52")
        export.export()
        assertEquals(mapOf(right.start to right.rmssd), variability())
    }

    @Test
    fun `a night that comes again with a heart that hardly varied is taken back, and its sleep stays`() = runBlocking {
        val start = hour - 2 * 3600 - fourHours
        varied(start, 31.0)
        export.export()
        assertEquals(mapOf(start to 31.0), variability())
        varied(start, null)
        export.export()
        assertEquals(emptyMap<Long, Double>(), variability())
        assertEquals(setOf("sleep-$start"), ids(connect.there<SleepSessionRecord>()))
    }

    /** From before what the usual export goes back to, but for the first one. */
    @Test
    fun `a night the user corrects keeps its place there, with the new times and stages`() = runBlocking {
        val start = hour - 20 * 86_400
        val end = start + 8 * 3600
        store.putSleep(night(start, end), listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "f")
        export.export()
        suspend fun there() = connect.there<SleepSessionRecord>().single().let { r ->
            listOf(r.metadata.clientRecordId, r.startTime.epochSecond, r.endTime.epochSecond, r.stages.single().startTime.epochSecond, r.stages.single().endTime.epochSecond)
        }
        assertEquals(listOf("health-traxk-sleep-$start", start, end, start, end), there())
        SleepAdjustmentsStore.save(app, start, end, start + 1_800, end + 600)
        store.queueDayExport(start)
        export.export()
        assertEquals(listOf("health-traxk-sleep-$start", start + 1_800, end + 600, start + 1_800, end), there())
        export.export()
        assertEquals("the next export keeps it", listOf("health-traxk-sleep-$start", start + 1_800, end + 600, start + 1_800, end), there())
        SleepAdjustmentsStore.save(app, start, end, start, end)
        store.queueDayExport(start)
        export.export()
        assertEquals(listOf("health-traxk-sleep-$start", start, end, start, end), there())
    }

    /** They told Health Connect of a correction at once or never. */
    @Test
    fun `a night corrected or hidden before this version is put right there, once`() = runBlocking {
        val (moved, hidden, left) = listOf(20, 15, 10).map { hour - it * 86_400 }
        val long = 8 * 3_600L
        listOf(moved, hidden, left).forEach { store.putSleep(night(it, it + long), emptyList(), "f$it") }
        export.export()
        SleepAdjustmentsStore.save(app, moved, moved + long, moved + 1_800, moved + long)
        SleepMarksStore.set(app, hidden, hidden + long, SleepMarks.Kind.HIDDEN)
        app.getSharedPreferences("health_connect", Context.MODE_PRIVATE).edit().remove("corrected_nights_queued").commit()
        val calls = ArrayList<FakeHealthConnect.Call>()
        connect.onCall = { calls += it }
        assertEquals(HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = false))
        assertEquals(mapOf("sleep-$moved" to moved + 1_800, "sleep-$left" to left), connect.there<SleepSessionRecord>().associate { ids(listOf(it)).single() to it.startTime.epochSecond })
        assertEquals("nobody touched it", emptyList<String>(), calls.flatMap { it.sends + it.takesBack }.filter { it.endsWith("-$left") })
        assertEquals("once", HealthConnectExport.AutomaticResult.SKIPPED, export.exportAutomatically(hasPending = false))
    }

    @Test
    fun `copies an earlier version left are taken back once, and what only Health Connect has stays`() = runBlocking {
        val month = 30 * 86_400L
        val old = hour - 3 * month
        val zone = ZoneOffset.ofHours(-3)
        fun sent(start: Long, end: Long) = SleepSessionRecord(
            Instant.ofEpochSecond(start), zone, Instant.ofEpochSecond(end), zone, Metadata.manualEntry("health-traxk-sleep-$start", 1),
        )
        connect.fake.insertRecords(listOf(sent(old, old + 28_800), sent(old + 300, old + 28_800), sent(old - month, old - month + 28_800)))
        store.putSleep(night(old + 300, old + 28_800), emptyList(), "f")
        store.putSleep(night(old - 2 * month, old - 2 * month + 28_800), emptyList(), "f")
        // It looks at all there is, so what is new doesn't wait for it.
        listOf(SecurityException("not allowed"), IllegalStateException("busy")).forEach { why ->
            connect.fake.overrides.readRecords = Stub { if (it!!.timeRangeFilter.startTime!! < Instant.ofEpochSecond(old)) throw why else null }
            assertEquals(HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = true))
            connect.fake.overrides.readRecords = null
            assertEquals("nobody could look for them", 3, connect.there<SleepSessionRecord>().size)
        }
        export.export()
        assertEquals(setOf("sleep-${old + 300}", "sleep-${old - month}"), ids(connect.there<SleepSessionRecord>()))
    }

    @Test
    fun `a backup restored on another phone fills its Health Connect`() = runBlocking {
        val days = hour - 10 * 86_400
        store.putMinutes(-10_800, List(10) { MinuteSample(days + it * 60L, steps = 100) })
        export.export()
        val other = FakeHealthConnect(installation = "other")
        HealthConnectExport(app, store, other) { 180 }.export()
        assertTrue(other.there<StepsRecord>().isNotEmpty())
    }

    @Test
    fun `a backup opened on another phone doesn't tell of what the old phone sent`() = runBlocking {
        walk(100)
        assertEquals(HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = true))
        val again = HealthConnectExport(app, store, connect) { 180 }
        assertEquals("the same phone, once the app is opened again", export.status.value, again.status.value)
        assertTrue(again.typeStatuses().any { it.lastExportMillis != null })

        val other = FakeHealthConnect(installation = "other")
        val there = HealthConnectExport(app, store, other) { 180 }
        assertEquals(HealthConnectExport.Status(), there.status.value)
        assertEquals(emptyList<Any>(), there.typeStatuses().mapNotNull { it.lastExportMillis ?: it.lastCount })
        // Nothing new came since, and the Health Connect of this phone has nothing yet.
        assertEquals(HealthConnectExport.AutomaticResult.EXPORTED, there.exportAutomatically(hasPending = false))
        assertTrue(other.there<StepsRecord>().isNotEmpty())
    }

    @Test
    fun `a workout of days ago that only now is kept is sent`() = runBlocking {
        export.exportAutomatically(hasPending = true)
        val confirmed = hour - 9 * 86_400
        val phones = hour - 6 * 86_400
        store.addConfirmedWorkout(workout(confirmed))
        store.putPhoneWorkout(workout(phones))
        assertEquals(HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = true))
        assertEquals(setOf("workout-$confirmed", "workout-$phones"), ids(connect.there<ExerciseSessionRecord>()))
        assertEquals("once", HealthConnectExport.AutomaticResult.SKIPPED, export.exportAutomatically(hasPending = false))
    }

    /** The workouts of this app that Health Connect has. */
    private suspend fun workoutsThere() = ids(connect.there<ExerciseSessionRecord>())

    /** The run that began at [start], as another app recorded it. */
    private suspend fun ranWithAnotherApp(start: Long) = connect.from("com.other") {
        val zone = ZoneOffset.ofHours(-3)
        insertRecords(
            listOf(
                ExerciseSessionRecord(
                    Instant.ofEpochSecond(start + 20), zone, Instant.ofEpochSecond(start + 1_790), zone, Metadata.manualEntry("w$start", 1),
                    ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
                ),
            ),
        )
    }

    @Test
    fun `a confirmed workout gives way there too, to the band's own record and to the phone's`() = runBlocking {
        val (byBand, byPhone, inLonger) = listOf(hour - 9 * 86_400, hour - 5 * 86_400, hour - 3 * 86_400)
        listOf(byBand, byPhone, inLonger).forEach { store.addConfirmedWorkout(workout(it)) }
        export.exportAutomatically(hasPending = true)
        assertEquals(setOf("workout-$byBand", "workout-$byPhone", "workout-$inLonger"), workoutsThere())

        // The band's file comes late, with the times it measured. The phone's is kept only once the app is opened again.
        val file = ActivityFileId(byBand + 40, -12, 4, 1, 1, 1)
        store.putBandWorkout(workout(byBand + 40), file.key())
        store.markParsed(file, ok = true, note = null)
        store.putPhoneWorkout(workout(byPhone + 25))
        // Five times as long: nothing in Health Connect itself says that the short one was a part of it.
        store.putPhoneWorkout(workout(inLonger - 3_600, inLonger + 5_400))
        export.exportAutomatically(hasPending = true)
        assertEquals(setOf("workout-${byBand + 40}", "workout-${byPhone + 25}", "workout-${inLonger - 3_600}"), workoutsThere())
    }

    @Test
    fun `a workout that another app has too is left to it, but not the VO2 max, which only the band has`() = runBlocking {
        store.putWorkout(workout(hour).copy(vo2max = 47), "band")
        export.export()
        assertEquals(setOf("workout-$hour"), workoutsThere())
        ranWithAnotherApp(hour)
        export.export()
        assertEquals(emptySet<String>(), workoutsThere())
        assertEquals(setOf("vo2-$hour"), ids(connect.there<Vo2MaxRecord>()))
    }

    @Test
    fun `one kind sent again leaves out what another app has too`() = runBlocking {
        val shared = hour - 90 * 86_400
        store.putWorkout(workout(shared).copy(ascentM = 80), "band")
        store.putWorkout(workout(hour).copy(ascentM = 40), "band")
        ranWithAnotherApp(shared)
        export.exportAll()
        assertEquals(setOf("climb-$hour"), ids(connect.there<ElevationGainedRecord>()))
        assertTrue(export.exportOnly("climb"))
        assertEquals(setOf("climb-$hour"), ids(connect.there<ElevationGainedRecord>()))
    }

    @Test
    fun `a part Health Connect won't let go keeps its workout there, and no other`() = runBlocking {
        val starts = List(4) { hour - (it + 1) * 86_400 }
        starts.forEach { store.putWorkout(workout(it).copy(ascentM = 40), "band") }
        export.exportAll()
        starts.forEach { ranWithAnotherApp(it) }
        connect.onCall = { require("health-traxk-climb-${starts[1]}" !in it.takesBack) { "not now" } }
        export.exportAll()
        assertEquals(setOf("workout-${starts[1]}"), workoutsThere())
        assertEquals(setOf("climb-${starts[1]}"), ids(connect.there<ElevationGainedRecord>()))
        connect.onCall = {}
        export.exportAll()
        assertEquals(emptySet<String>(), workoutsThere() + ids(connect.there<ElevationGainedRecord>()))
    }

    @Test
    fun `a first sending that failed is told of after the app is opened again`() = runBlocking {
        walk(100)
        connect.fake.overrides.insertRecords = Stub { throw IllegalStateException("quota") }
        assertEquals(HealthConnectExport.AutomaticResult.RETRY, export.exportAutomatically(hasPending = true))
        assertTrue(HealthConnectExport(app, store, connect) { 180 }.status.value.failed)
    }

    @Test
    fun `a workout taken back that Health Connect wouldn't let go goes with the next export`() = runBlocking {
        val start = hour - 6 * 86_400
        store.addConfirmedWorkout(workout(start))
        export.exportAutomatically(hasPending = true)
        store.removeConfirmedWorkout(start)
        connect.fake.overrides.deleteRecords = Stub { throw IllegalStateException("busy") }
        assertEquals("the rest still goes", HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = true))
        assertEquals(setOf("workout-$start"), workoutsThere())
        connect.fake.overrides.deleteRecords = null
        assertEquals(HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = false))
        assertEquals(emptySet<String>(), workoutsThere())
        assertEquals(HealthConnectExport.AutomaticResult.SKIPPED, export.exportAutomatically(hasPending = false))
    }

    /** What Health Connect has of this app of what is ever taken back by its name. */
    private suspend fun names() = ids(
        connect.there<SleepSessionRecord>() + connect.there<HeartRateVariabilityRmssdRecord>() + connect.there<RespiratoryRateRecord>() +
            connect.there<ExerciseSessionRecord>() + connect.there<ElevationGainedRecord>() + connect.there<ActivityIntensityRecord>(),
    )

    /** An export Health Connect doesn't let take [name] back, and the ones after it. */
    private suspend fun goesLater(name: String) {
        assertTrue("$name isn't there to begin with", name in names())
        connect.onCall = { check("health-traxk-$name" !in it.takesBack) { "not now" } }
        assertEquals("$name holds up the rest", HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = true))
        assertTrue("$name went at once", name in names())
        connect.onCall = {}
        assertEquals("$name isn't waited for", HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = false))
        assertFalse("$name stayed", name in names())
        assertEquals("$name", HealthConnectExport.AutomaticResult.SKIPPED, export.exportAutomatically(hasPending = false))
    }

    /** All of it from before what the usual export goes back to. */
    @Test
    fun `whatever Health Connect wouldn't let go goes with the next export`() = runBlocking {
        val long = 8 * 3_600L
        val nights = List(6) { hour - (28 - it) * 86_400 }
        val (hidden, again) = nights.chunked(3)
        val (shared, idle) = listOf(hour - 20 * 86_400, hour - 10 * 86_400)
        nights.forEach {
            store.putSleep(night(it, it + long), emptyList(), "f$it")
            store.putHrv(HealthStore.Hrv(it, it + long, -10_800, 42.0, 90, 80), "f$it")
            store.putBreaths(it, it + long, -10_800, 14.0, "f$it")
        }
        store.putWorkout(workout(shared).copy(ascentM = 40), "band")
        fun moved(intensity: Int) = store.putMinutes(-10_800, List(10) { MinuteSample(idle + it * 60L, steps = 140, heartRate = 100, intensity = intensity) })
        moved(3)
        export.export()

        val kinds = listOf("sleep", "hrv", "breathing")
        kinds.zip(hidden).forEach { (kind, start) ->
            SleepMarksStore.set(app, start, start + long, SleepMarks.Kind.HIDDEN)
            store.queueDayExport(start)
            goesLater("$kind-$start")
        }
        // The band sends the night again, and it began a little later.
        kinds.zip(again).forEach { (kind, start) ->
            store.putSleep(night(start + 300, start + long), emptyList(), "f$start")
            store.putHrv(HealthStore.Hrv(start + 300, start + long, -10_800, 42.0, 90, 80), "f$start")
            store.putBreaths(start + 300, start + long, -10_800, 14.0, "f$start")
            store.queueDayExport(start)
            goesLater("$kind-$start")
        }
        ranWithAnotherApp(shared)
        store.queueDayExport(shared)
        goesLater("climb-$shared")
        assertEquals(emptySet<String>(), workoutsThere())
        // The band's own measure comes late, and found no effort in them.
        moved(7)
        store.queueDayExport(idle)
        goesLater("intensity-$idle")
        assertEquals(again.flatMap { start -> kinds.map { "$it-${start + 300}" } }.toSet(), names())
    }

    /** By the copy of a night only what it reads there tells it. */
    @Test
    fun `an export that can't look for what was recorded again isn't done`() = runBlocking {
        val start = hour - 20 * 86_400
        store.putSleep(night(start, start + 28_800), emptyList(), "f")
        export.export()
        store.putSleep(night(start + 300, start + 28_800), emptyList(), "f")
        store.queueDayExport(start)
        connect.fake.overrides.readRecords = Stub { if (it?.recordType == SleepSessionRecord::class) throw IllegalStateException("busy") else null }
        assertEquals(HealthConnectExport.AutomaticResult.RETRY, export.exportAutomatically(hasPending = true))
        connect.fake.overrides.readRecords = null
        assertEquals(HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = false))
        assertEquals(setOf("sleep-${start + 300}"), names())
    }

    @Test
    fun `a workout that left the app isn't counted as held back any more`() = runBlocking {
        val start = hour - 6 * 86_400
        store.addConfirmedWorkout(workout(start))
        ranWithAnotherApp(start)
        export.export()
        assertEquals(setOf(start), export.leftOut)
        store.removeConfirmedWorkout(start)
        export.exportAutomatically(hasPending = true)
        assertEquals(emptySet<Long>(), export.leftOut)
    }

    @Test
    fun `what was held back goes with the next export, however old, also when repeating is allowed in the middle of one`() = runBlocking {
        val old = hour - 90 * 86_400
        store.putWorkout(workout(hour), "band")
        store.putWorkout(workout(old), "band")
        ranWithAnotherApp(hour)
        ranWithAnotherApp(old)
        export.exportAll()
        assertEquals(setOf(hour, old), export.leftOut)
        assertEquals(emptySet<String>(), workoutsThere())

        walk(100)
        connect.fake.overrides.insertRecords = Stub { export.skipShared = false; null }
        assertEquals(HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = true))
        connect.fake.overrides.insertRecords = null
        assertEquals("this one had already looked", emptySet<String>(), workoutsThere())
        assertEquals(HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = false))
        assertEquals(setOf("workout-$hour", "workout-$old"), workoutsThere())
        assertEquals(emptySet<Long>(), export.leftOut)
        assertEquals(HealthConnectExport.AutomaticResult.SKIPPED, export.exportAutomatically(hasPending = false))
    }

    @Test
    fun `a month that couldn't be sent goes with the next export`() = runBlocking {
        export.exportAutomatically(hasPending = true)
        // As an import leaves it: no file of the band waits for the export.
        val start = hour - 9 * 86_400
        store.putWorkout(workout(start), "import")
        connect.fake.overrides.insertRecords = Stub { throw IllegalStateException("quota") }
        assertEquals("Failed: IllegalStateException", export.export(full = true))
        assertTrue(export.status.value.failed)
        connect.fake.overrides.insertRecords = null
        assertEquals(HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = false))
        assertEquals(setOf("workout-$start"), workoutsThere())
        assertTrue(!export.status.value.failed)
    }

    @Test
    fun `the workouts kept before this version are sent once`() = runBlocking {
        val (confirmed, phones, files) = listOf(hour - 50 * 86_400, hour - 45 * 86_400, hour - 42 * 86_400)
        store.putWorkout(workout(confirmed), HealthStore.CONFIRMED_FILE)
        store.putWorkout(workout(phones), HealthStore.PHONE_FILE)
        store.putWorkout(workout(files), HealthStore.TRACK_FILE)
        assertEquals(HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = false))
        assertEquals(setOf("workout-$confirmed", "workout-$phones"), workoutsThere())
        // The person deletes one there, and nothing brings it back.
        connect.fake.deleteRecords(ExerciseSessionRecord::class, emptyList(), listOf("health-traxk-workout-$phones"))
        assertEquals(HealthConnectExport.AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = true))
        assertEquals(setOf("workout-$confirmed"), workoutsThere())
    }

    @Test
    fun `how many went and when are told of the same export`() = runBlocking {
        store.putWorkout(workout(hour - 3 * 86_400), "band")
        export.export()
        fun told() = export.typeStatuses().first { it.key == "workout" }
        val sent = told()
        assertEquals(1, sent.lastCount)
        // This one goes back a day, and finds no workout there.
        export.export()
        assertEquals(sent, told())
        store.deleteWorkoutsRange(0, hour)
        assertTrue(export.exportOnly(sent.key))
        assertEquals("sent again, with none there", sent, told())
    }

    @Test
    fun `active minutes older than an export goes back stay with the phone that sent them`() = runBlocking {
        store.putMinutes(-10_800, List(5) { MinuteSample(hour - 40 * 86_400 + it * 60L, steps = 110, intensity = 3) })
        export.exportAll()
        assertEquals(1, activeStretches().size)
        val other = FakeHealthConnect(installation = "other")
        HealthConnectExport(app, store, other) { 180 }.export()
        assertEquals(emptyList<Record>(), other.there<ActivityIntensityRecord>())
    }

    @Test
    fun `a day's active calories add up to what the app shows`() = runBlocking {
        val midnight = java.time.LocalDate.now().minusDays(2).atStartOfDay(ZoneId.systemDefault())
        val day = midnight.toEpochSecond()
        val offset = midnight.offset.totalSeconds
        store.putMinutes(offset, List(200) { MinuteSample(day + 36_000 + it * 60L, steps = 60, activeKcal = 3) })
        store.putSummary(DailySummary(day, offset, steps = 12_000, activeKcal = 480), day + 86_000)
        export.export()
        assertEquals(480.0, connect.there<ActiveCaloriesBurnedRecord>().sumOf { it.energy.inKilocalories }, 0.5)
    }

    private val writeTotals = HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class)

    private fun totalSentBefore(start: Long) = TotalCaloriesBurnedRecord(
        Instant.ofEpochSecond(start), ZoneOffset.ofHours(-3), Instant.ofEpochSecond(start + 900), ZoneOffset.ofHours(-3),
        Energy.kilocalories(31.0), Metadata.manualEntry("health-traxk-total-kcal-$start", 1),
    )

    /** Health Connect adds the body at rest to the active calories by itself, but only where no app wrote a total. The band's leaves the rest out. */
    @Test
    fun `the band's total calories aren't sent, and those of earlier versions are taken back`() = runBlocking {
        connect.permissions.replaceGrantedPermissions(HealthConnectExport.PERMISSIONS + writeTotals)
        connect.fake.insertRecords(listOf(totalSentBefore(hour - 200 * 86_400), totalSentBefore(hour)))
        store.putMinutes(-10_800, List(10) { MinuteSample(hour + it * 60L, steps = 60, activeKcal = 3, totalKcal = 4) })
        connect.fake.overrides.deleteRecords = Stub { throw IllegalStateException("busy") }
        assertTrue(export.export().startsWith("Exported"))
        assertEquals("tried again by the next export", 2, connect.there<TotalCaloriesBurnedRecord>().size)
        connect.fake.overrides.deleteRecords = null
        export.export()
        assertEquals(emptyList<Record>(), connect.there<TotalCaloriesBurnedRecord>())
        assertEquals(30.0, connect.there<ActiveCaloriesBurnedRecord>().sumOf { it.energy.inKilocalories }, 1e-6)
    }

    @Test
    fun `nobody is asked for total calories any more`() = runBlocking {
        assertTrue(writeTotals !in export.wanted())
        assertTrue(export.typeStatuses().none { it.permission == writeTotals })
        store.putMinutes(-10_800, List(10) { MinuteSample(hour + it * 60L, steps = 60, activeKcal = 3, totalKcal = 4) })
        assertTrue(export.export().startsWith("Exported"))
        assertEquals(emptyList<Record>(), connect.there<TotalCaloriesBurnedRecord>())
    }

    @Test
    fun `only what was allowed is written and a phone without a type isn't asked for it`() = runBlocking {
        walk(110)
        connect.permissions.replaceGrantedPermissions(setOf(HealthPermission.getWritePermission(StepsRecord::class)))
        export.export()
        assertTrue(connect.there<StepsRecord>().isNotEmpty())
        assertTrue(connect.there<ActivityIntensityRecord>().isEmpty())
        val permission = HealthPermission.getWritePermission(ActivityIntensityRecord::class)
        assertTrue(permission in export.wanted())
        connect.missing = setOf(androidx.health.connect.client.HealthConnectFeatures.FEATURE_ACTIVITY_INTENSITY)
        assertTrue(permission !in export.wanted())
        assertTrue(export.typeStatuses().none { it.permission == permission })
    }

    @Test
    fun `a type granted before Health Connect takes it doesn't hold back the rest`() = runBlocking {
        connect.missing = setOf(androidx.health.connect.client.HealthConnectFeatures.FEATURE_MINDFULNESS_SESSION)
        WellbeingStore.save(app, Wellbeing.Breathing(hour, 180, "box", null, null, null, null))
        walk(50)
        export.export()
        assertTrue(connect.there<StepsRecord>().isNotEmpty())
        assertTrue(connect.there<MindfulnessSessionRecord>().isEmpty())
    }

    @Test
    fun `Today's pressure comes from the copy`() = runBlocking {
        assertNull(export.latestPressure())
        val cuff = ExternalRow("u", "pressure", hour, hour, null, 121.0, 78.0, app = "com.cuff")
        store.putExternal(listOf(cuff), 1)
        assertEquals(cuff, export.latestPressure())
    }
}
