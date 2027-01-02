package club.touchtech.openmemeband.health

import android.database.AbstractWindowedCursor
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.ui.settings.reading
import club.touchtech.openmemeband.ui.today.reportDays
import club.touchtech.openmemeband.ui.today.ReportReading
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery
import club.touchtech.openmemeband.protocol.activity.HeartRates
import club.touchtech.openmemeband.protocol.activity.LightMovement
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.ManualSample
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.NightMotion
import club.touchtech.openmemeband.protocol.activity.PulseDrop
import club.touchtech.openmemeband.protocol.activity.PulseFalls
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.protocol.activity.SleepOverlap
import club.touchtech.openmemeband.protocol.activity.SleepSession
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.WorkoutField
import club.touchtech.openmemeband.protocol.activity.WorkoutSuggestions
import club.touchtech.openmemeband.protocol.data.ExternalDays
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.DayField
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone
import kotlin.math.abs
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
import org.robolectric.annotation.Config

/**
 * What each query of the health database gives back, column by column, so its code can be moved around
 * safely. [HealthStoreTest] covers rebuilding, deleting and upgrading. JUnit 4, for Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthStoreQueriesTest {
    private lateinit var store: HealthStore

    @Before
    fun open() {
        File(RuntimeEnvironment.getApplication().filesDir, "sleep_marks.json").delete()
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private val day = 1_795_132_800L

    @Test
    fun `since when other apps have told of anything`() {
        assertNull(store.earliestExternal())
        fun row(id: String, at: Long) = ExternalRow(id, "steps", at, at + 60, null, 10.0, null, null, app = "com.example")
        store.putExternal(listOf(row("b", day + 500), row("a", day + 100)), 1)
        assertEquals(day + 100, store.earliestExternal())
    }

    /** A raw file with nothing readable in it: only its ID matters to these queries. */
    private fun raw(ts: Long, type: Int, subtype: Int, detail: Int) =
        ActivityFile.parse(ActivityFileId(ts, -12, 4, type, subtype, detail).toBytes() + ByteArray(5) { it.toByte() })

    private fun text(sql: String): String? = store.readableDatabase.rawQuery(sql, null).use { if (it.moveToFirst()) it.getString(0) else null }

    private fun sleep(start: Long, end: Long, source: Int = 3, nap: Boolean = false) =
        HealthStore.Sleep(start, end, -10_800, 61, 302, 93, 14, 77, 55, 96, nap, source)

    private fun workout(start: Long, end: Long = start + 1_800) = HealthStore.Workout(
        start = start, end = end, tz = -10_800, sport = 1, fileSubtype = 22, durationS = 1_790, distanceM = 5_010, kcal = 301,
        avgHr = 141, maxHr = 172, minHr = 91, steps = 6_003, avgPaceS = 358, avgCadence = 164, ascentM = 31, descentM = 29, load = 88,
        effect = 3.5, phoneGps = false, vo2max = 46, vo2maxLevel = 4, recoveryHours = 19, anaerobicEffect = 1.25, aerobicLevel = 3,
        anaerobicLevel = 2, loadLevel = 5, vitalityGain = 12,
    )

    // --- raw files ---

    @Test
    fun `raw files come back whole, by time, and by whether they were read`() {
        val details = raw(day + 60, 0, 0, 0)
        val summary = raw(day, 0, 0, 1)
        val failed = raw(day + 120, 0, 9, 0)
        listOf(details, summary, failed).forEach(store::putRaw)
        store.markParsed(summary.id, ok = true, note = null)
        store.markParsed(failed.id, ok = false, note = "no parser")

        assertEquals(listOf(summary.id, details.id, failed.id), store.rawFiles().map { it.id }.toList())
        assertArrayEquals(summary.raw, store.rawFiles().first().raw)
        assertEquals(listOf(details.id, failed.id), store.rawFiles(onlyUnparsed = true).map { it.id }.toList())
        assertEquals(listOf(details.id), store.pendingRawFiles().map { it.id }.toList())
        assertEquals(2, store.unparsedRawCount())
        assertEquals("no parser", text("SELECT note FROM raw_files WHERE key = '${failed.id.key()}'"))
        assertTrue(System.currentTimeMillis() / 1000 - store.receivedAt(details.id)!! in 0..600)
        assertNull(store.receivedAt(raw(5, 0, 0, 0).id))
    }

    @Test
    fun `at the same time the finer detail type comes first`() {
        val files = listOf(raw(day, 1, 22, 0), raw(day, 1, 22, 2), raw(day, 1, 22, 1))
        files.forEach(store::putRaw)
        assertEquals(listOf(2, 1, 0), store.rawFiles().map { it.id.detailType }.toList())
        assertEquals(listOf(2, 1, 0), store.pendingRawFiles().map { it.id.detailType }.toList())
    }

    @Test
    fun `a damaged file is left out, and the others still come`() {
        val good = listOf(raw(day, 0, 8, 0), raw(day + 2, 0, 8, 0)).onEach(store::putRaw).map { it.id }
        store.writableDatabase.execSQL("INSERT INTO raw_files (key, ts, type, subtype, detail, bytes, parsed) VALUES ('damaged', ${day + 1}, 0, 8, 0, X'00', 0)")
        assertEquals(good, store.rawFiles().map { it.id }.toList())
        assertEquals(good, store.pendingRawFiles().map { it.id }.toList())
        assertEquals(good, store.trainingRawFiles().map { it.first.id }.toList())
    }

    /** Whether the database goes straight to the files that wait and to those of a night, or reads every stored file to find them. */
    private fun goesStraight(): Boolean {
        val queries = store.asked {
            store.pendingRawFiles().count()
            store.unparsedRawCount()
            store.allDaySleepRawFiles(day, day).count()
        }.filter { "FROM raw_files" in it }
        assertEquals(queries.toString(), 3, queries.count { "bytes" !in it })
        return queries.flatMap(store::plan).filter { "raw_files" in it }.all { "INDEX" in it }
    }

    @Test
    fun `finding a few files doesn't read them all, also in a database from before the indexes`() {
        assertTrue(goesStraight())
        store.writableDatabase.run { listOf("raw_files_waiting", "raw_files_kind").forEach { execSQL("DROP INDEX $it") } }
        assertFalse(goesStraight())
        store.close()
        assertTrue(goesStraight())
    }

    @Test
    fun `the database opens and answers though an index can't be made`() {
        store.putRaw(raw(day, 0, 8, 0))
        store.writableDatabase.run { execSQL("DROP INDEX raw_files_waiting"); execSQL("CREATE TABLE raw_files_waiting (x)") }
        store.close()
        assertEquals(1, store.pendingRawFiles().count())
        assertEquals(1, store.unparsedRawCount())
    }

    @Test
    fun `only the tables asked for are counted`() {
        store.putRaw(raw(day, 0, 8, 0))
        val queries = store.asked { assertEquals(mapOf("raw_files" to 1, "sleep" to 0), store.counts("raw_files", "sleep")) }
        assertEquals(listOf("SELECT COUNT(*) FROM raw_files", "SELECT COUNT(*) FROM sleep"), queries)
        assertEquals(24, store.counts().size)
    }

    @Test
    fun `read files wait for the export until it is acknowledged`() {
        val files = (0..2).map { raw(day + it, 0, 0, 0) }
        files.forEach { store.putRaw(it); store.markParsed(it.id, ok = true, note = null) }
        val pending = store.pendingHealthExport()
        assertEquals(files.map { it.id.timestamp }, pending.fileTimes)
        assertEquals(3, store.pendingHealthFileCount())

        // One read again meanwhile goes to the back of the queue, so this acknowledgement leaves it.
        store.markParsed(files[0].id, ok = true, note = null)
        store.acknowledgeHealthExport(pending.sequence)
        assertEquals(listOf(files[0].id.timestamp), store.pendingHealthExport().fileTimes)
        store.acknowledgeHealthExport(0)
        assertEquals(1, store.pendingHealthExportCount())
    }

    @Test
    fun `workouts no file of the band tells of wait for the export under their own start`() {
        val (confirmed, phones, band) = listOf(day, day + 10_000, day + 20_000)
        store.putWorkout(workout(confirmed), HealthStore.CONFIRMED_FILE)
        store.putWorkout(workout(phones), HealthStore.PHONE_FILE)
        store.putWorkout(workout(band), "band")
        store.queueWorkoutsExport(HealthStore.CONFIRMED_FILE, HealthStore.PHONE_FILE)
        assertEquals(listOf(confirmed, phones), store.pendingHealthExport().fileTimes.sorted())
        assertEquals("only the band's files are told as files", 0, store.pendingHealthFileCount())
        assertEquals(2, store.pendingHealthExportCount())
        store.acknowledgeHealthExport(store.pendingHealthExport().sequence)

        // Of a time, those that share some of it.
        store.queueWorkoutsExport(HealthStore.CONFIRMED_FILE, from = confirmed + 1_800, to = confirmed + 3_600)
        store.queueWorkoutsExport(HealthStore.CONFIRMED_FILE, from = confirmed - 600, to = confirmed)
        assertEquals(emptyList<Long>(), store.pendingHealthExport().fileTimes)
        store.queueWorkoutsExport(HealthStore.CONFIRMED_FILE, from = confirmed + 1_799, to = confirmed + 3_600)
        assertEquals(listOf(confirmed), store.pendingHealthExport().fileTimes)

        // One that is gone is told apart from one that is only waiting, and from the band's files.
        store.markParsed(raw(day + 30_000, 1, 1, 1).id, ok = true, note = null)
        val before = store.pendingHealthExport().sequence
        assertEquals(emptyList<Long>(), store.workoutsTakenBack(before))
        store.removeConfirmedWorkout(confirmed)
        assertEquals(emptyList<Long>(), store.workoutsTakenBack(before))
        assertEquals(listOf(confirmed), store.workoutsTakenBack(store.pendingHealthExport().sequence))
        assertEquals(1, store.pendingHealthFileCount())
    }

    @Test
    fun `a day the export is to come back to waits as what changes again meanwhile does, and is no file`() {
        val night = day - 90 * 86_400
        store.queueDayExport(night)
        store.queueDayExport(day)
        assertEquals(listOf(night, day), store.pendingHealthExport().fileTimes)
        assertEquals(0 to 2, store.pendingHealthFileCount() to store.pendingHealthExportCount())
        val going = store.pendingHealthExport().sequence
        assertEquals("nothing to take back whole", emptyList<Long>(), store.workoutsTakenBack(going))
        store.queueDayExport(night)
        store.acknowledgeHealthExport(going)
        assertEquals(listOf(night), store.pendingHealthExport().fileTimes)
    }

    @Test
    fun `sleep and training files are picked by their kind`() {
        val nap = raw(day, 0, 7, 0)
        val allDay = raw(day + 1, 0, 8, 0)
        val summary = raw(day + 2, 0, 0, 1)
        val workout = raw(day + 3, 1, 22, 1)
        val others = listOf(raw(day + 4, 0, 0, 0), raw(day + 5, 0, 3, 0), raw(day + 6, 1, 22, 0), raw(day + 7, 1, 22, 2))
        (others + workout + summary + allDay + nap).forEach(store::putRaw)
        store.writableDatabase.execSQL("UPDATE raw_files SET received_at = ts * 1000 + 5999")

        assertEquals(listOf(nap.id, allDay.id), store.allDaySleepRawFiles().map { it.id }.toList())
        assertEquals(
            listOf(allDay.id to day + 6, summary.id to day + 7, workout.id to day + 8),
            store.trainingRawFiles().map { (file, received) -> file.id to received }.toList(),
        )
    }

    @Test
    fun `the sleep files of a night are those named up to three days from it`() {
        val far = 3 * 86_400L
        val (before, first, last, after) = listOf(day - far - 1, day - far, day + 28_800 + far, day + 28_801 + far).map { raw(it, 0, 8, 0) }
        listOf(after, last, first, before).forEach(store::putRaw)
        store.writableDatabase.execSQL("INSERT INTO raw_files (key, ts, type, subtype, detail, bytes, parsed) VALUES ('damaged', $day, 0, 8, 0, X'00', 1)")

        assertEquals(listOf(first.id, last.id), store.allDaySleepRawFiles(day, day + 28_800).map { it.id }.toList())
        assertEquals(listOf(before.id, first.id, last.id, after.id), store.allDaySleepRawFiles().map { it.id }.toList())
    }

    @Test
    fun `a sleep, its hrv and a workout lead back to their raw file`() {
        val night = raw(day, 0, 8, 0)
        val run = raw(day + 40_000, 1, 22, 1)
        store.putRaw(night)
        store.putRaw(run)
        store.putSleep(sleep(day, day + 20_000), emptyList(), night.id.key())
        store.putHrv(HealthStore.Hrv(day, day + 20_000, 0, 41.5, 9, 8), night.id.key())
        store.putHrv(HealthStore.Hrv(day - 90_000, day - 70_000, 0, 30.0, 9, 8), "gone")
        store.putWorkout(workout(day + 40_000), run.id.key())
        store.importBatch { it.workout(workout(day + 80_000)) }

        assertEquals(night.id, store.sleepRawFile(day)!!.id)
        assertNull(store.sleepRawFile(day + 1))
        assertEquals(night.id, store.hrvRawFile(day + 10, day + 100)!!.id)
        assertNull(store.hrvRawFile(day - 90_000, day - 70_000))
        assertEquals(run.id, store.workoutSummaryFile(day + 40_000)!!.id)
        assertNull("no file holds an import", store.workoutSummaryFile(day + 80_000))
    }

    @Test
    fun `a workout leads to the file with its seconds, whatever order the files came in`() {
        val start = day + 40_000
        val seconds = raw(start, 1, 22, 0)
        // Its summary and its route, another sport's file from the same second, and what a deleted workout left behind.
        listOf(raw(start, 1, 22, 1), raw(start, 1, 22, 2), raw(start, 1, 3, 0), seconds, raw(day, 1, 22, 0), raw(day + 60_000, 0, 22, 0)).forEach(store::putRaw)
        store.putWorkout(workout(start), null)
        store.putWorkout(workout(day + 60_000), null)

        assertEquals(seconds.id, store.workoutDetailsFile(start)?.id)
        assertNull("its workout was deleted", store.workoutDetailsFile(day))
        assertNull("only a file of another kind is that old", store.workoutDetailsFile(day + 60_000))
    }

    @Test
    fun `corrected sleep readings only reach the sessions of that exact file`() {
        val file = raw(day, 0, 8, 0)
        store.putRaw(file)
        store.putSleep(sleep(day, day + 20_000), emptyList(), file.id.key())
        store.putSleep(sleep(day + 40_000, day + 44_000), emptyList(), "another")
        fun session(start: Long, end: Long) = SleepSession(start, end, 0, 8, false, emptyList(), avgHr = 61, avgSpo2 = null)

        val changed = ActivityFile.parse(file.raw.copyOf().also { it[it.size - 1] = 9 })
        store.correctSleepReadings(changed, listOf(session(day, day + 20_000)))
        assertEquals("another revision of the file", 55, store.sleeps(day, day + 1).single().avgHr)

        store.correctSleepReadings(file, listOf(session(day, day + 19_999), session(day + 40_000, day + 44_000)))
        assertEquals(listOf(55, 55), store.sleeps(0, Long.MAX_VALUE).map { it.avgHr })

        store.correctSleepReadings(file, listOf(session(day, day + 20_000)))
        assertEquals(sleep(day, day + 20_000).copy(avgHr = 61, avgSpo2 = null), store.sleeps(day, day + 1).single())
    }

    // --- minutes, days and spot readings ---

    @Test
    fun `every minute field lands in its own column`() {
        store.putMinutes(
            -10_800,
            listOf(MinuteSample(day, 11, 12, 13, 14, 15, 16, 17, bodyEnergy = 18, intensity = 19, abnormalHr = true), MinuteSample(day + 60)),
        )
        val band = HealthStore.ReadingOrigin.BAND
        assertEquals(
            listOf(
                HealthStore.Minute(day, -10_800, 11, 12, 13, 14, 15, 16, 17, 18, band, band, band),
                HealthStore.Minute(day + 60, -10_800, null, null, null, null, null, null, null, null, band, band, band),
            ),
            store.minutes(day, day + 61),
        )
        assertEquals("19/1", text("SELECT intensity || '/' || abnormal FROM minutes WHERE ts = $day"))
        assertEquals("the end is open", 1, store.minutes(day, day + 60).size)
    }

    private val fullDay = DailySummary(
        time = day, zoneOffsetSeconds = -10_800, steps = 8_001, activeKcal = 402, restingHr = 53, maxHr = 164, minHr = 44, avgHr = 75,
        avgStress = 26, maxStress = 87, minStress = 8, standingMask = 0b1011, totalKcal = 2_109, recoveryHours = 10, maxSpo2 = 99, minSpo2 = 92,
        avgSpo2 = 96, trainingLoadDay = 13, trainingLoadWeek = 214, trainingLoadLevel = 2, vitalityLow = 5, vitalityMedium = 6, vitalityHigh = 7,
        vitalityTotal = 118, vitalitySuggestedType = 1, vitalitySuggestedMin = 20, fitnessStatus = 21, fitnessLevel = 22, fatigueLevel = 23,
        trainingStress = 24,
    )

    private val storedDay = HealthStore.Summary(
        time = day, tz = -10_800, steps = 8_001, activeKcal = 402, totalKcal = 2_109, restingHr = 53, maxHr = 164, minHr = 44, avgHr = 75,
        avgStress = 26, standingHours = 3, avgSpo2 = 96, vitalityTotal = 118, vitalityToday = 18, loadDay = 13, loadWeek = 214, loadLevel = 2,
        recoveryHours = 10, updatedAt = day + 500, vitalityLow = 5, vitalityMedium = 6, vitalityHigh = 7, stepsOffset = 0, stepsBand = 8_001,
        kcalOffset = 0, kcalBand = 402, minSpo2 = 92, maxStress = 87, minStress = 8, standingMask = 0b1011,
    )

    private fun hiddenDayColumns() = text(
        "SELECT max_stress || ' ' || min_stress || ' ' || max_spo2 || ' ' || min_spo2 || ' ' || standing_mask || ' ' || vitality_suggest_type || ' ' || " +
            "vitality_suggest_min || ' ' || fitness_status || ' ' || fitness_level || ' ' || fatigue_level || ' ' || training_stress FROM summaries",
    )

    @Test
    fun `every field of a day lands in its own column`() {
        store.putSummary(fullDay, day + 500)
        assertEquals(storedDay, store.summary(day, day + 1))
        assertEquals("87 8 99 92 11 1 20 21 22 23 24", hiddenDayColumns())
        assertNull(store.summary(day + 1, day + 86_400))
        assertNull("the end is open", store.summary(day - 86_400, day))
    }

    @Test
    fun `a later copy of the day gathers what each one said`() {
        store.putSummary(fullDay, day + 500)
        store.putSummary(
            DailySummary(
                day, -10_800, steps = 9_000, maxHr = 150, minHr = 40, maxStress = 90, minStress = 0, standingMask = 0b0100, maxSpo2 = 98, minSpo2 = 90,
                restingHr = 0, avgHr = 77,
            ),
            day + 200_000,
        )
        assertEquals(
            storedDay.copy(
                steps = 9_000, stepsBand = 9_000, minHr = 40, avgHr = 77, standingHours = 4, updatedAt = day + 86_400,
                minSpo2 = 90, maxStress = 90, standingMask = 0b1111,
            ),
            store.summary(day, day + 1),
        )
        assertEquals("90 8 99 90 15 1 20 21 22 23 24", hiddenDayColumns())
    }

    /** Each extreme of the day, and how many seconds into the day it happened. */
    private fun extremes() = listOf("max_hr", "min_hr", "max_spo2", "min_spo2")
        .map { text("SELECT $it || '@' || COALESCE(${it}_ts - ts, '?') FROM summaries") }

    @Test
    fun `when an extreme of the day happened goes with the value that stays`() {
        store.putSummary(fullDay.copy(maxHrTime = day + 100, minHrTime = day + 200, maxSpo2Time = day + 300, minSpo2Time = day + 400), day + 500)
        assertEquals(listOf("164@100", "44@200", "99@300", "92@400"), extremes())
        assertEquals(storedDay.copy(maxHrTime = day + 100, minHrTime = day + 200, minSpo2Time = day + 400), store.summary(day, day + 1))

        // A lower maximum loses, a lower minimum wins, the same value has a newer time, and a new minimum comes without one.
        store.putSummary(
            DailySummary(
                day, -10_800, maxHr = 150, maxHrTime = day + 1_000, minHr = 40, minHrTime = day + 1_100, maxSpo2 = 99, maxSpo2Time = day + 1_200,
                minSpo2 = 90,
            ),
            day + 2_000,
        )
        val gathered = listOf("164@100", "40@1100", "99@1200", "90@?")
        assertEquals(gathered, extremes())

        store.putSummary(DailySummary(day, -10_800, maxHr = 164, minHr = 40), day + 3_000)
        store.putSummary(DailySummary(day, -10_800, maxHrTime = day + 9), day + 4_000)
        assertEquals("the same values undated, and a time without a value", gathered, extremes())
    }

    @Test
    fun `an imported extreme has no time until the band gives it one`() {
        store.importBatch { it.day(day, -10_800, listOf(100, 101, 102, 103, 44, 164, 106, 107, 108, 96, 92, 99, 7)) }
        assertEquals(listOf("164@?", "44@?", "99@?", "92@?"), extremes())
        store.putSummary(fullDay.copy(maxHrTime = day + 100, minHr = 50, minHrTime = day + 200), day + 500)
        assertEquals("only what the band agrees with", listOf("164@100", "44@?", "99@?", "92@?"), extremes())
    }

    @Test
    fun `a backfill writes the training columns and leaves the counts alone`() {
        store.importBatch { it.day(day, -10_800, listOf(100, 101, 102, 103, 104, 105, 106, 107, 108, 109, 110, 111, 7)) }
        store.backfillSummary(fullDay, day + 500)
        assertEquals(
            HealthStore.Summary(
                day, -10_800, 100, 101, null, 102, 105, 104, 103, 106, 3, 109, null, null, loadLevel = 2, recoveryHours = 10, updatedAt = day + 500,
                vitalityLow = 5, vitalityMedium = 6, vitalityHigh = 7, minSpo2 = 110, maxStress = 108, minStress = 107, standingMask = 7,
            ),
            store.summary(day, day + 1),
        )
        assertEquals("108 107 111 110 7 1 20 21 22 23 24", hiddenDayColumns())
        store.backfillSummary(fullDay.copy(time = day + 86_400), day)
        assertEquals("only a stored day", 1, store.counts()["summaries"])
    }

    @Test
    fun `loads and resting heart rates come oldest first`() {
        store.putSummary(DailySummary(day + 86_400, 0, restingHr = 51), day)
        store.putSummary(DailySummary(day, 0, restingHr = 50, trainingLoadDay = 9), day)
        store.putSummary(DailySummary(day - 86_400, 0, restingHr = 0, trainingLoadDay = 4), day)
        val date = LocalDate.ofEpochDay(day / 86_400)
        assertEquals(listOf(date.minusDays(1) to 4, date to 9, date.plusDays(1) to null), store.dayLoads())
        assertEquals(listOf(RestingDay(date, 50, false), RestingDay(date.plusDays(1), 51, false)), store.restingHrs(date.minusDays(9), date.plusDays(9)))
        assertEquals(listOf(RestingDay(date, 50, false)), store.restingHrs(date, date))
        store.putWorkout(workout(day), null)
        store.putWorkout(workout(day + 9_000).copy(load = null), null)
        assertEquals(listOf(day to 88), store.workoutLoads())
    }

    @Test
    fun `only days no band file filled in count as imported`() {
        store.importBatch { it.day(day, -10_800, List(13) { i -> if (i == 2) 52 else null }) }
        store.putSummary(DailySummary(day + 86_400, 0, restingHr = 51), day)
        val date = LocalDate.ofEpochDay(day / 86_400)
        assertEquals(listOf(RestingDay(date, 52, true), RestingDay(date.plusDays(1), 51, false)), store.restingHrs(date.minusDays(9), date.plusDays(9)))
    }

    @Test
    fun `a day's summary is found by its own date, wherever it was recorded`() {
        val date = LocalDate.of(2026, 12, 10)
        val zones = listOf("America/Sao_Paulo", "Asia/Tokyo", "Pacific/Kiritimati", "Etc/GMT+12").map(ZoneId::of)
        zones.forEachIndexed { i, zone ->
            val midnight = date.plusDays(i * 2L).atStartOfDay(zone)
            store.putSummary(DailySummary(midnight.toEpochSecond(), midnight.offset.totalSeconds, steps = 100L + i, restingHr = 50 + i, trainingLoadDay = i), day)
        }
        val days = List(9) { date.plusDays(it - 1L) }
        assertEquals(listOf(null, 100, null, 101, null, 102, null, 103, null), days.map { store.summary(it)?.steps })
        zones.forEach { assertEquals(listOf(null, 100, null, 101, null, 102, null, 103, null), store.dailySteps(days, it)) }
        assertEquals(List(4) { date.plusDays(it * 2L) to 50 + it }, store.restingHrs(days.first(), days.last()).map { it.day to it.bpm })
        assertEquals(List(4) { date.plusDays(it * 2L) to it }, store.dayLoads())
    }

    @Test
    fun `hours on foot an import only counted aren't added to the band's`() {
        fun import() = store.importBatch { it.day(day, -10_800, List(13) { i -> if (i == 12) (1 shl 10) - 1 else null }) }
        val eight = 0xFF shl 9
        import()
        store.putSummary(DailySummary(day, -10_800, standingMask = eight), day + 60_000)
        assertEquals("the band has less of the day so far", 10, store.summary(day, day + 1)!!.standingHours)
        val twelve = 0xFFF shl 9
        store.putSummary(DailySummary(day, -10_800, standingMask = twelve), day + 70_000)
        assertEquals(12, store.summary(day, day + 1)!!.standingHours)
    }

    @Test
    fun `an import doesn't bring back a workout the user deleted`() {
        store.putWorkout(workout(day), null)
        assertEquals(1, store.deleteWorkoutsRange(day, day + 1))
        assertTrue(store.readImportAuditSnapshot().toLookup { StoredFields.NONE }.isDeletedWorkout(day, day + 60))
        var added = true
        store.importBatch { added = it.workout(workout(day)) }
        assertFalse(added)
        assertEquals(emptyList<HealthStore.Workout>(), store.workouts())
    }

    @Test
    fun `time awake or out of bed comes by session`() {
        val awake = HealthStore.Stage(day + 600, day + 900, SleepStage.AWAKE)
        val up = HealthStore.Stage(day + 900, day + 960, SleepStage.OUT_OF_BED)
        store.putSleep(sleep(day, day + 7_200), listOf(HealthStore.Stage(day, day + 600, SleepStage.DEEP), awake, up), "a")
        store.putSleep(sleep(day + 90_000, day + 97_200), listOf(HealthStore.Stage(day + 90_000, day + 97_200, SleepStage.LIGHT)), "b")
        assertEquals(mapOf(day to listOf(awake, up)), store.awakeStages(0, Long.MAX_VALUE))
        assertEquals(emptyMap<Long, List<HealthStore.Stage>>(), store.awakeStages(day + 7_200, Long.MAX_VALUE))
    }

    @Test
    fun `a period's totals say nothing where nothing was recorded`() {
        assertEquals(HealthStore.Aggregate(null, null, null, null, null, null, null), store.aggregate(day, day + 600))
        store.putMinutes(
            0,
            listOf(
                MinuteSample(day, steps = 10, distanceM = 7, activeKcal = 3, heartRate = 60, stress = 20),
                MinuteSample(day + 60, steps = 0, activeKcal = 1, heartRate = 61, spo2 = 97),
                MinuteSample(day + 600, steps = 500, heartRate = 180),
            ),
        )
        assertEquals(HealthStore.Aggregate(10, 4, 2, 7, 61, 20, 97, minHr = 60, maxHr = 61, minSpo2 = 97), store.aggregate(day, day + 600))
    }

    @Test
    fun `a day's steps are the larger of its minutes and its summary`() {
        store.putMinutes(0, listOf(MinuteSample(day, steps = 300), MinuteSample(day + 60, steps = 40), MinuteSample(day + 86_400, steps = 90)))
        store.putSummary(DailySummary(day, 0, steps = 250), day)
        store.putSummary(DailySummary(day + 86_400, 0, steps = 100), day)
        val days = (0L..2L).map { LocalDate.ofEpochDay(day / 86_400 + it) }
        assertEquals(listOf(340, 100, null), store.dailySteps(days, ZoneId.of("UTC")))
    }

    @Test
    fun `a day's steps are not counted twice after a zero that was no reset`() {
        store.putMinutes(0, listOf(MinuteSample(day, steps = 5_000)))
        // Right after a reconnect the band can say 0 once and then go on from where it was.
        listOf(5_000L, 0L, 5_000L).forEach { store.putSummary(DailySummary(day, 0, steps = it), day) }
        val date = LocalDate.ofEpochDay(day / 86_400)
        assertEquals("the zero is stored as a reset", 10_000, store.summary(date)?.steps)
        assertEquals(listOf(5_000), store.dailySteps(listOf(date), ZoneId.of("UTC")))
    }

    @Test
    fun `a period's averages count what was measured by hand, as the day's page does`() {
        store.putMinutes(0, listOf(MinuteSample(day, steps = 10, heartRate = 60, stress = 20), MinuteSample(day + 60, heartRate = 64)))
        store.putManual(
            listOf(
                ManualSample(day + 30, ManualKind.HEART_RATE, 80),
                ManualSample(day + 30, ManualKind.STRESS, 41),
                ManualSample(day + 30, ManualKind.SPO2, 97),
                ManualSample(day + 40, ManualKind.SPO2, 94),
                ManualSample(day + 50, ManualKind.TEMPERATURE, 3_310, 3_655),
                ManualSample(day + 600, ManualKind.SPO2, 80),
            ),
        )
        assertEquals(HealthStore.Aggregate(10, null, null, null, 68, 31, 96, minHr = 60, maxHr = 80, minSpo2 = 94), store.aggregate(day, day + 600))
    }

    @Test
    fun `spot readings keep both values and where they came from`() {
        store.putManual(listOf(ManualSample(day + 1, ManualKind.TEMPERATURE, 3_310, 3_655), ManualSample(day, ManualKind.SPO2, 97)))
        store.importBatch { it.manual(day, ManualKind.SPO2, 90); it.manual(day, ManualKind.STRESS, 30) }
        val band = HealthStore.ReadingOrigin.BAND
        assertEquals(
            setOf(
                HealthStore.Manual(day, ManualKind.SPO2, 97, null, band),
                HealthStore.Manual(day, ManualKind.STRESS, 30, null, HealthStore.ReadingOrigin.MI_FITNESS),
                HealthStore.Manual(day + 1, ManualKind.TEMPERATURE, 3_310, 3_655, band),
            ),
            store.manual(day, day + 2).toSet(),
        )
        assertEquals("the end is open", 2, store.manual(day, day + 1).size)
    }

    @Test
    fun `half hours average the pulse and add the steps`() {
        val at = day / 1800 * 1800
        store.putMinutes(
            0,
            listOf(
                MinuteSample(at, steps = 10, distanceM = 5, heartRate = 60),
                MinuteSample(at + 1_740, steps = 30, distanceM = 5, heartRate = 80),
                MinuteSample(at + 1_800, steps = 0, distanceM = 0, heartRate = 0),
                MinuteSample(at + 3_600, steps = 7, distanceM = 5, heartRate = 0),
            ),
        )
        assertEquals(listOf(Triple(at, 70, 40), Triple(at + 3_600, null, 7)), store.halfHours(at, at + 7_200))
    }

    @Test
    fun `the last reading is the newest minute with a pulse or steps`() {
        assertNull(store.lastReading())
        store.putMinutes(0, listOf(MinuteSample(day, steps = 10, heartRate = 0), MinuteSample(day + 120, steps = 0, heartRate = 0)))
        assertEquals(day, store.lastReading())
        store.putMinutes(0, listOf(MinuteSample(day + 60, steps = 0, heartRate = 64)))
        assertEquals(day + 60, store.lastReading())
    }

    // --- importing ---

    @Test
    fun `an import fills gaps, keeps the larger counts and leaves the band's readings`() {
        store.putMinutes(0, listOf(MinuteSample(day, steps = 50, distanceM = 9, heartRate = 70)))
        store.importBatch { it.minute(day, -10_800, 40, 12, 3, 99, 95, 21) }
        assertEquals(
            HealthStore.Minute(
                day, 0, 50, 12, 3, null, 70, 95, 21, null,
                HealthStore.ReadingOrigin.BAND, HealthStore.ReadingOrigin.MI_FITNESS, HealthStore.ReadingOrigin.MI_FITNESS,
            ),
            store.minutes(day, day + 1).single(),
        )
        store.importBatch {
            it.dayTraining(day, 0, List(9) { null })
            assertNull(store.summary(day, day + 1))
            it.dayTraining(day, 0, listOf(1, 2, 3, 4, 5, null, 7, 8, 9))
        }
        val imported = store.summary(day, day + 1)!!
        assertEquals(listOf(1, 2, 3, 4, 12), imported.run { listOf(loadDay, loadWeek, loadLevel, vitalityTotal, vitalityToday) })
        assertEquals(listOf(5, null, 7), imported.run { listOf(vitalityLow, vitalityMedium, vitalityHigh) })
        assertEquals("8 9", text("SELECT vitality_suggest_type || ' ' || vitality_suggest_min FROM summaries"))
    }

    @Test
    fun `an import says what was new`() {
        store.putWorkout(workout(day), "band")
        store.putSleep(sleep(day + 40_000, day + 60_000).copy(score = null), emptyList(), "band")
        store.importBatch {
            assertTrue(it.vo2(day, 44, null))
            assertFalse(it.vo2(day, 45, 3))
            assertFalse(it.workout(workout(day + 900)))
            assertTrue("one that only touches it", it.workout(workout(day + 1_800)))
            assertTrue(it.sleepScore(day + 40_000, 66))
            assertFalse(it.sleepScore(day + 40_000, 67))
            it.sleep(sleep(day + 41_000, day + 61_000, MiFitnessExport.SLEEP_SOURCE), emptyList())
        }
        assertEquals(listOf(true, false), store.workouts().map { it.imported })
        assertEquals("the band's night stays", sleep(day + 40_000, day + 60_000).copy(score = 66), store.sleeps(0, Long.MAX_VALUE).single())
        assertThrows(IllegalStateException::class.java) { store.importBatch { it.vo2(day + 1, 40, 1); error("bad row") } }
        assertEquals(1, store.counts()["vo2max"])
    }

    @Test
    fun `days recorded in another time zone stay on their own date`() {
        val usual = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Manaus")) // UTC-4; the band's days began in UTC-3.
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            (0L..3L).forEach { back ->
                store.putSummary(DailySummary(today.minusDays(back).atStartOfDay(zone).toEpochSecond() - 3_600, -10_800, restingHr = 50 + back.toInt()), day)
            }
            assertEquals(listOf(53, 52, 51, 50), reportDays(store, 4).map { it.values[ReportReading.RESTING_HR] })
            val measured = DailyMeasures.read(store, today.minusDays(2), today, zone).restingHr
            assertEquals((0L..2L).associate { today.minusDays(it).toEpochDay() to 50.0 + it }, measured)
        } finally {
            TimeZone.setDefault(usual)
        }
    }

    /** The start of [day]'s date in UTC-3, where the band was. */
    private val midnight = day + 10_800

    @Test
    fun `an import read in another zone fills the band's day instead of hiding it`() {
        // The band's day began at midnight in UTC-3; the file is read on a phone in UTC-4, and later in UTC+9.
        store.putSummary(DailySummary(midnight, -10_800, steps = 8_000, trainingLoadDay = 90, restingHr = 53), day + 86_400)
        listOf(midnight + 3_600 to -14_400, midnight - 43_200 to 32_400).forEach { (start, tz) ->
            store.importBatch {
                it.day(start, tz, List(13) { i -> when (i) { 0 -> 7_000; 2 -> 60; 9 -> 96; else -> null } })
                it.dayTraining(start, tz, listOf(10, 70) + List(7) { null })
            }
            val shown = store.summary(LocalDate.ofEpochDay(day / 86_400))!!
            assertEquals(listOf(8_000, 53, 90, 70, 96), listOf(shown.steps, shown.restingHr, shown.loadDay, shown.loadWeek, shown.avgSpo2))
            assertEquals(1, store.counts()["summaries"])
        }
    }

    @Test
    fun `the band's day takes over one imported in another zone`() {
        store.importBatch { it.day(midnight + 3_600, -14_400, List(13) { i -> when (i) { 0 -> 7_000; 9 -> 96; else -> null } }) }
        store.putSummary(DailySummary(midnight, -10_800, steps = 8_000, trainingLoadDay = 90), day + 86_400)
        assertEquals(1, store.counts()["summaries"])
        val shown = store.summary(midnight, midnight + 1)!!
        assertEquals(listOf(8_000, 90, 96), listOf(shown.steps, shown.loadDay, shown.avgSpo2))
    }

    @Test
    fun `a day stored twice by an earlier version shows the band's copy, once`() {
        store.putSummary(DailySummary(midnight, -10_800, steps = 8_000, trainingLoadDay = 90, restingHr = 53), day + 86_400)
        store.writableDatabase.execSQL("INSERT INTO summaries (ts, tz, steps, resting_hr) VALUES (${midnight + 3_600}, -14400, 10, 60)")
        val date = LocalDate.ofEpochDay(day / 86_400)
        assertEquals(8_000, store.summary(date)!!.steps)
        assertEquals(listOf(date to 90), store.dayLoads())
        assertEquals(listOf(RestingDay(date, 53, imported = false)), store.restingHrs(date, date))
    }

    @Test
    fun `the import audit sees which fields are taken`() {
        store.putMinutes(0, listOf(MinuteSample(day, steps = 1, activeKcal = 1, spo2 = 97), MinuteSample(day + 60, distanceM = 4, heartRate = 60, stress = 9)))
        assertEquals(
            mapOf(
                day to StoredFields(
                    MiFitnessImportAudit.MINUTE_STEPS or MiFitnessImportAudit.MINUTE_KCAL or MiFitnessImportAudit.MINUTE_SPO2,
                    MiFitnessImportAudit.Counts(steps = 1, kcal = 1),
                ),
                day + 60 to StoredFields(
                    MiFitnessImportAudit.MINUTE_DISTANCE or MiFitnessImportAudit.MINUTE_HR or MiFitnessImportAudit.MINUTE_STRESS,
                    MiFitnessImportAudit.Counts(distanceM = 4),
                ),
            ),
            store.minuteFields((0L..1_200L).map { day + it * 60 }),
        )
        assertTrue(store.minuteFields(emptyList()).isEmpty())

        // One day per figure.
        val masks = linkedMapOf(
            "steps" to DayField.STEPS, "active_kcal" to DayField.KCAL,
            "resting_hr" to DayField.RESTING_HR, "avg_hr" to DayField.AVG_HR, "min_hr" to DayField.MIN_HR, "max_hr" to DayField.MAX_HR,
            "avg_stress" to DayField.AVG_STRESS, "min_stress" to DayField.MIN_STRESS, "max_stress" to DayField.MAX_STRESS,
            "avg_spo2" to DayField.AVG_SPO2, "min_spo2" to DayField.MIN_SPO2, "max_spo2" to DayField.MAX_SPO2, "standing_mask" to DayField.STANDING,
            "load_day" to DayField.LOAD_DAY, "load_week" to DayField.LOAD_WEEK, "load_level" to DayField.LOAD_LEVEL,
            "vitality_total" to DayField.VITALITY_TOTAL, "vitality_low" to DayField.VITALITY_LOW, "vitality_medium" to DayField.VITALITY_MEDIUM,
            "vitality_high" to DayField.VITALITY_HIGH, "vitality_today" to DayField.VITALITY_TODAY,
            "vitality_suggest_type" to DayField.VITALITY_SUGGESTED_TYPE, "vitality_suggest_min" to DayField.VITALITY_SUGGESTED_MIN,
        ).mapValues { it.value.bit }
        masks.keys.forEachIndexed { i, c -> store.writableDatabase.execSQL("INSERT INTO summaries (ts, $c) VALUES ($i, 1)") }
        store.putManual(listOf(ManualSample(day, ManualKind.STRESS, 30)))
        store.importBatch { it.vo2(day, 44, null) }
        store.putWorkout(workout(day), null)
        store.putSleep(sleep(1_000, 2_000), emptyList(), "a")
        store.putSleep(sleep(3_000, 4_000, MiFitnessExport.SLEEP_SOURCE).copy(score = null), emptyList(), "b")

        val found = store.readImportAuditSnapshot().toLookup { if (it == 7L) StoredFields(5, MiFitnessImportAudit.Counts(steps = 3)) else StoredFields.NONE }

        assertEquals(masks.values.toList(), masks.keys.indices.map { found.summaryFieldMask(it.toLong()) })
        assertEquals(0, found.summaryFieldMask(day))
        assertEquals(5, found.minuteFieldMask(7))
        assertEquals(3, found.minuteCounts(7).steps)
        assertEquals(MiFitnessImportAudit.Counts(steps = 1), found.summaryCounts(0))
        assertEquals(MiFitnessImportAudit.Counts(kcal = 1), found.summaryCounts(1))
        assertTrue(found.hasManual(day, ManualKind.STRESS.ordinal))
        assertFalse(found.hasManual(day, ManualKind.SPO2.ordinal))
        assertTrue(found.hasVo2Max(day))
        assertTrue(found.hasOverlappingWorkout(day + 1_799, day + 1_900))
        assertFalse(found.hasOverlappingWorkout(day + 1_800, day + 1_900))
        assertEquals(
            mapOf(
                SleepOverlap.Session(1_000, 2_000, rank = 3, staged = true, pulse = true) to true,
                SleepOverlap.Session(3_000, 4_000, rank = 0, staged = true, pulse = true, imported = true) to false,
            ),
            found.sleeps(),
        )
    }

    // --- the whole store ---

    @Test
    fun `what the band fills in is counted for the diagnostics, never told`() {
        // With the option off the band has 0 for the light and the movement of every minute.
        store.putMinutes(0, listOf(MinuteSample(day, light = 321, bodyMomentum = 0, sportType = 7), MinuteSample(day + 60, light = 0, bodyMomentum = 0)))
        store.putSummary(fullDay.copy(maxHrTime = day + 100), day)
        store.putSleep(sleep(day, day + 20_000).copy(inBed = day - 480), emptyList(), "a")
        store.putWorkout(workout(day), "band")
        store.putWorkoutFields(day, mapOf(5 to 4_321L, 28 to 9L, 30 to 0L))
        // What an import brought says nothing about the band.
        store.importBatch {
            it.minute(day + 120, 0, 5, 1, 1, 70, 98, 10)
            it.day(day - 86_400, 0, List(13) { 50 })
            it.sleep(sleep(day - 86_400, day - 66_400, MiFitnessExport.SLEEP_SOURCE), emptyList())
        }
        assertEquals(
            listOf(
                "2 minutes: energy 0, abnormal 0, light 1, body_momentum 0, activity_type 0, sport_type 1, energy_state 0, energy_change 0, hr_before_abnormal 0",
                "1 days: max_hr_ts 1, min_hr_ts 0, max_spo2_ts 0, min_spo2_ts 0, recovery_hours 1, fitness_status 1, fitness_level 1, " +
                    "fatigue_level 1, training_stress 1",
                "1 nights: in_bed 1",
                "1 workouts: distance_m 1, field 28 1",
            ),
            store.filledIn(),
        )
    }

    @Test
    fun `the oldest record of any kind is the earliest`() {
        assertNull(store.earliest())
        store.putSummary(DailySummary(day, 0), day)
        store.putManual(listOf(ManualSample(day - 1, ManualKind.STRESS, 30)))
        assertEquals(day - 1, store.earliest())
        store.putWorkout(workout(day - 9_000), null)
        assertEquals(day - 9_000, store.earliest())
        store.putSleep(sleep(day - 20_000, day - 10_000), emptyList(), "a")
        assertEquals(day - 20_000, store.earliest())
        store.putMinutes(0, listOf(MinuteSample(day - 30_000)))
        assertEquals(day - 30_000, store.earliest())
    }

    @Test
    fun `each measurement's newest time leaves imported readings out`() {
        store.putMinutes(0, listOf(MinuteSample(day, steps = 1, heartRate = 60, spo2 = 97, stress = 9)))
        store.importBatch {
            it.minute(day + 60, 0, 5, null, null, 70, 98, 10)
            it.vo2(day + 5, 44, null)
            it.workout(workout(day + 40_000))
            it.sleep(sleep(day + 50_000, day + 60_000), emptyList())
        }
        store.putWorkout(workout(day), null)
        store.putSummary(DailySummary(day - 86_400, 0, vitalityTotal = 0), day)
        assertEquals(
            mapOf(
                HealthStore.Measured.STEPS to day + 60,
                HealthStore.Measured.HEART_RATE to day,
                HealthStore.Measured.SPO2 to day,
                HealthStore.Measured.STRESS to day,
                HealthStore.Measured.VO2 to day + 1_800,
                HealthStore.Measured.WORKOUT to day + 1_800,
                HealthStore.Measured.VITALITY to day - 86_400,
            ),
            store.lastMeasured(),
        )
    }

    @Test
    fun `a workout that measured VO2 max counts as a measurement of it`() {
        store.putWorkout(workout(day).copy(vo2max = 44), null)
        assertEquals(day + 1_800, store.lastMeasured()[HealthStore.Measured.VO2])
    }

    @Test
    fun `a dump gives the columns even when empty and refuses other tables`() {
        var columns = emptyList<String>()
        val rows = mutableListOf<Long>()
        store.dump("vo2max", header = { columns = it.toList() }) { rows += it.getLong(0) }
        assertEquals(listOf("ts", "value", "level"), columns)
        assertTrue(rows.isEmpty())
        store.importBatch { it.vo2(9, 40, null); it.vo2(8, 41, null) }
        store.dump("vo2max", header = { }) { rows += it.getLong(0) }
        assertEquals(listOf(8L, 9L), rows)
        assertThrows(IllegalArgumentException::class.java) { store.dump("raw_files", header = { }) { } }
        HealthStore.EXPORT_TABLES.forEach { store.dump(it, header = { }) { } }
    }

    @Test
    fun `a long table is dumped whole and in order, without going back to its first row for each part`() {
        fun fill(table: String, columns: String, values: String) = store.writableDatabase.execSQL(
            "WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i + 1 FROM n WHERE i < 11999) INSERT INTO $table ($columns) SELECT $values FROM n",
        )
        fill("minutes", "ts, tz, steps", "$day + i * 60, -10800, i % 90")
        // Two readings a second, from the band and from the phone, in three workouts.
        fill("route", "workout, ts, source", "$day + i / 4000 * 9000, $day + i / 4000 * 9000 + i / 2, i % 2")
        listOf(Triple("minutes", "ts", false), Triple("route", "workout, ts, source", false), Triple("route", "source, ts, workout", true)).forEach { (table, by, asked) ->
            val wanted = store.readableDatabase.rawQuery("SELECT $by FROM $table ORDER BY $by", null).use { c -> c.map { r -> List(c.columnCount) { r.getLong(it) } } }
            val seen = mutableListOf<List<Long>>()
            var again = 0
            store.dump(table, by.split(", ").takeIf { asked }, header = { }) { c ->
                if ((c as AbstractWindowedCursor).window.startPosition > 0) again++
                seen += by.split(", ").map { c.getLong(c.getColumnIndexOrThrow(it)) }
            }
            assertEquals(table, 12_000, seen.size)
            assertEquals(table, wanted, seen)
            assertEquals("rows of $table that Android read the table again for", 0, again)
        }
        assertThrows("two rows with the same time could part", IllegalArgumentException::class.java) { store.dump("route", listOf("ts"), header = { }) { } }
    }

    @Test
    fun `a snapshot opens on its own with every row`() {
        store.putWorkout(workout(day), null)
        val dir = Files.createTempDirectory("snapshot").toFile()
        try {
            store.snapshotTo(dir)
            SQLiteDatabase.openDatabase(File(dir, "health.db").path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                assertEquals(HealthStore.SCHEMA_VERSION, db.version)
                assertEquals(day, db.rawQuery("SELECT start FROM workouts", null).use { it.moveToFirst(); it.getLong(0) })
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    // --- sleep and hrv ---

    @Test
    fun `a night keeps every field and its stages`() {
        val night = sleep(day, day + 20_000).copy(inBed = day - 480)
        val stages = listOf(HealthStore.Stage(day, day + 600, SleepStage.LIGHT), HealthStore.Stage(day + 600, day + 1_200, SleepStage.REM))
        store.putSleep(night, stages.reversed(), "a")
        assertEquals(night, store.sleeps(day, day + 1).single())
        assertEquals(stages, store.stages(night))
        assertTrue("one that only touches it", store.sleeps(day + 20_000, day + 30_000).isEmpty())
        assertTrue(store.sleeps(day - 100, day).isEmpty())
    }

    @Test
    fun `a better source takes a night's place and a weaker one doesn't`() {
        fun sources() = store.sleeps(0, Long.MAX_VALUE).map { it.source }
        val stage = listOf(HealthStore.Stage(day, day + 600, SleepStage.DEEP))
        store.putSleep(sleep(day, day + 9_000, MiFitnessExport.SLEEP_SOURCE), stage, HealthStore.IMPORT_FILE)
        for (better in listOf(8, 2, 3)) {
            store.putSleep(sleep(day + 60, day + 9_000, better), emptyList(), "a")
            assertEquals(listOf(better), sources())
        }
        assertTrue("the replaced night's stages go too", store.stages(sleep(day, day + 9_000)).isEmpty())
        for (weaker in listOf(2, 8, MiFitnessExport.SLEEP_SOURCE)) {
            store.putSleep(sleep(day, day + 9_000, weaker), stage, "b")
            assertEquals(listOf(3), sources())
        }
        store.putSleep(sleep(day - 9_000, day + 60), emptyList(), "c")
        assertEquals("one that only touches it stays", 2, sources().size)
    }

    @Test
    fun `a nap or a piece of the night never takes the whole night out`() {
        val night = sleep(day, day + 28_800, 8)
        fun starts() = store.sleeps(0, Long.MAX_VALUE).map { it.start }
        store.putSleep(night, emptyList(), "a")
        store.putSleep(sleep(day + 28_740, day + 30_600, 2).copy(nap = true), emptyList(), "b")
        assertEquals(listOf(day + 28_740, day), starts())
        for (source in listOf(8, 2, 3)) store.putSleep(sleep(day + 25_200, day + 28_800, source), emptyList(), "c")
        assertEquals(listOf(day + 28_740, day), starts())
    }

    @Test
    fun `a night sent again keeps the score an import gave it`() {
        store.putSleep(sleep(day, day + 20_000).copy(score = null), emptyList(), "band")
        store.importBatch { it.sleepScore(day, 81) }
        store.putSleep(sleep(day, day + 20_600).copy(score = null), emptyList(), "band")
        assertEquals(81, store.sleeps(0, Long.MAX_VALUE).single().score)
    }

    @Test
    fun `a night sent again without its time in bed keeps it`() {
        store.putSleep(sleep(day, day + 20_000).copy(inBed = day - 480), emptyList(), "band")
        store.putSleep(sleep(day, day + 20_600), emptyList(), "band")
        assertEquals(day - 480, store.sleeps(0, Long.MAX_VALUE).single().inBed)
    }

    @Test
    fun `reading the band's files again keeps an imported night that a piece of sleep overlaps`() {
        store.putSleep(sleep(day, day + 28_800, MiFitnessExport.SLEEP_SOURCE), listOf(HealthStore.Stage(day, day + 600, SleepStage.DEEP)), HealthStore.IMPORT_FILE)
        store.rebuild { store.putSleep(sleep(day + 25_200, day + 28_800, 8), emptyList(), "none") }
        assertEquals(listOf(day), store.sleeps(0, Long.MAX_VALUE).map { it.start })
        assertEquals(1, store.stages(sleep(day, day + 28_800)).size)
    }

    private fun correct(recorded: HealthStore.Sleep, start: Long, end: Long) =
        assertTrue(SleepAdjustmentsStore.save(RuntimeEnvironment.getApplication(), recorded.start, recorded.end, start, end))

    @Test
    fun `a corrected night has its new times, minutes and stages, and the record is there to go back to`() {
        val night = sleep(day, day + 27_000).copy(deepMin = 90, lightMin = 330, remMin = 0, awakeMin = 30, inBed = day - 480)
        val stages = listOf(
            HealthStore.Stage(day, day + 1_800, SleepStage.AWAKE), HealthStore.Stage(day + 1_800, day + 21_600, SleepStage.LIGHT),
            HealthStore.Stage(day + 21_600, day + 27_000, SleepStage.DEEP),
        )
        store.putSleep(night, stages, "a")
        correct(night, day + 3_600, day + 25_200)
        val corrected = night.copy(
            start = day + 3_600, end = day + 25_200, deepMin = 60, lightMin = 300, awakeMin = 0, score = null, recorded = Span(day, day + 27_000),
        )
        assertEquals(corrected, store.sleeps(day, day + 86_400).single())
        assertEquals(listOf(stages[1].copy(start = day + 3_600), stages[2].copy(end = day + 25_200)), store.stages(corrected))
        assertTrue("before it began", store.sleeps(day, day + 3_600).isEmpty())
        assertTrue("after it was over", store.sleeps(day + 25_200, day + 86_400).isEmpty())
        assertEquals("everything", corrected, store.sleeps(0, Long.MAX_VALUE).single())
        correct(night, night.start, night.end)
        assertEquals(night, store.sleeps(day, day + 86_400).single())
        assertEquals(stages, store.stages(night))
    }

    @Test
    fun `a night whose corrected end is on another day is found on that day`() {
        val night = sleep(day - 18_000, day + 1_800)
        store.putSleep(night, emptyList(), "a")
        correct(night, night.start, day - 600)
        assertTrue(store.sleeps(day, day + 86_400).isEmpty())
        assertEquals(1, store.sleeps(day - 86_400, day).size)
        correct(night, day + 90_000 - 18_000, day + 90_000)
        assertTrue(store.sleeps(day - 86_400, day).isEmpty())
        assertEquals(1, store.sleeps(day + 86_400, day + 2 * 86_400).size)
    }

    @Test
    fun `the times given to a whole night aren't those of a piece of it`() {
        val night = sleep(day, day + 27_000)
        correct(night, day + 1_800, day + 25_200)
        store.putSleep(sleep(day, day + 10_000), emptyList(), "a")
        store.putSleep(sleep(day + 12_000, day + 27_000), emptyList(), "a")
        assertEquals(listOf(day + 12_000 to day + 27_000, day + 1_800 to day + 10_000), store.sleeps(0, Long.MAX_VALUE).map { it.start to it.end })
    }

    @Test
    fun `a corrected session can be a nap, and its figures stay when another sleep is hidden`() {
        val nap = sleep(day, day + 9_000)
        val hidden = sleep(day + 8_000, day + 9_600, 2)
        for (s in listOf(nap, hidden)) store.putSleep(s, emptyList(), "a")
        store.putHrv(HealthStore.Hrv(day, day + 9_000, -10_800, 41.5, 12, 9), "a")
        val app = RuntimeEnvironment.getApplication()
        SleepMarksStore.set(app, nap.start, nap.end, SleepMarks.Kind.NAP)
        SleepMarksStore.set(app, hidden.start, hidden.end, SleepMarks.Kind.HIDDEN)
        correct(nap, day + 9_600, day + 18_000)
        assertEquals(listOf(true to day + 9_600), store.sleeps(0, Long.MAX_VALUE).map { it.nap to it.start })
        assertEquals(1, store.hrv(0, Long.MAX_VALUE).size)
    }

    @Test
    fun `the hrv with the most usable windows stays, and the closest night is found`() {
        val good = HealthStore.Hrv(day, day + 20_000, -10_800, 41.5, 12, 9)
        store.putHrv(good, "a")
        store.putHrv(HealthStore.Hrv(day + 5_000, day + 21_000, 0, 20.0, 12, 8), "a")
        assertEquals(listOf(good), store.hrv(0, Long.MAX_VALUE))
        store.putHrv(good.copy(end = day + 20_100, rmssd = 43.0), "a")
        assertEquals("as good: the newer one", 43.0, store.hrvFor(day, day + 20_000)!!, 0.0)

        store.putHrv(HealthStore.Hrv(day + 20_100, day + 30_000, 0, 60.0, 5, 5), "a")
        assertEquals(60.0, store.hrvFor(day + 19_000, day + 25_000)!!, 0.0)
        assertEquals(43.0, store.hrvFor(day + 10_000, day + 20_200)!!, 0.0)
        assertNull(store.hrvFor(day + 30_000, day + 40_000))
        assertEquals("by when the night ended", listOf(43.0), store.hrv(day + 20_100, day + 30_000).map { it.rmssd })
    }

    @Test
    fun `every figure of a night's movement lands in its own column`() {
        val night = HealthStore.Motion(day, day + 20_000, -10_800, NightMotion(19_800, 310, 41, 2_950))
        val restless = HealthStore.Motion(day + 90_000, day + 110_000, -14_400, NightMotion(20_000, 900, 250, 58))
        assertTrue(store.putMotion(restless, "b"))
        assertTrue(store.putMotion(night, "a"))
        assertEquals(listOf(night, restless), store.motion(0, Long.MAX_VALUE))
        assertEquals("one that touches the time asked for", listOf(night), store.motion(day + 19_999, day + 90_000))
    }

    @Test
    fun `a night's movement is of the same record as its sleep, the later one unless that is only a piece`() {
        fun stored() = store.motion(0, Long.MAX_VALUE)
        val whole = HealthStore.Motion(day, day + 20_000, 0, NightMotion(20_000, 300, 40, 3_000))
        assertTrue(store.putMotion(whole, "a"))
        assertFalse("a piece of it", store.putMotion(whole.copy(start = day + 11_000, night = whole.night.copy(seconds = 9_000)), "a"))
        assertEquals(listOf(whole), stored())
        val later = whole.copy(start = day + 300, end = day + 20_100, night = whole.night.copy(seconds = 19_700))
        assertTrue("later, though a little shorter", store.putMotion(later, "b"))
        assertEquals(listOf(later), stored())
        assertFalse("an older file read again", store.putMotion(whole, "a", newer = false))
        assertFalse("itself read again", store.putMotion(later, "b", newer = false))
        assertEquals(listOf(later), stored())
        assertTrue("an older file with much more of it", store.putMotion(whole.copy(end = day + 40_000), "a", newer = false))
        assertEquals(day + 40_000, stored().single().end)
    }

    // --- workouts ---

    @Test
    fun `every field of a workout lands in its own column`() {
        store.putWorkout(workout(day), "band")
        assertEquals(workout(day), store.workout(day))
        assertNull(store.workout(day + 1))
        val bare = HealthStore.Workout(
            day + 9_000, day + 9_600, 0, 8, 8, null, null, null, null, null, null, null, null, null, null, null, null, null,
        )
        store.putWorkout(bare, null)
        assertEquals(listOf(bare, workout(day)), store.workouts())
    }

    @Test
    fun `a workout's other fields come back by name, and only the last file's`() {
        store.putWorkoutFields(day, mapOf(5 to 30_000L, 11 to 24.3, 12 to 41.3f, 28 to 9L))
        assertEquals(mapOf(WorkoutField.DISTANCE to 30_000.0, WorkoutField.AVG_SPEED to 24.3, WorkoutField.MAX_SPEED to 41.3), store.workoutFields(day))
        assertEquals("one nobody can name is kept too", "9", text("SELECT value FROM workout_fields WHERE workout = $day AND field = 28"))
        store.putWorkoutFields(day, mapOf(5 to 31_000L))
        assertEquals(mapOf(WorkoutField.DISTANCE to 31_000.0), store.workoutFields(day))
        assertTrue(store.workoutFields(day + 1).isEmpty())
    }

    @Test
    fun `a backfill writes a workout's training columns only`() {
        val old = workout(day).copy(
            vo2max = null, vo2maxLevel = null, recoveryHours = null, anaerobicEffect = null, aerobicLevel = null, anaerobicLevel = null,
            loadLevel = null, vitalityGain = null,
        )
        store.putWorkout(old, "band")
        store.backfillWorkout(workout(day).copy(steps = 1, load = 1))
        assertEquals(workout(day), store.workout(day))
        store.backfillWorkout(workout(day + 5))
        assertEquals("only a stored one", 1, store.workouts().size)
    }

    @Test
    fun `the newest vo2 max up to a time comes from a workout or an import`() {
        assertNull(store.latestVo2(Long.MAX_VALUE))
        store.putWorkout(workout(day), "band")
        store.importBatch { it.vo2(day + 5_000, 44, 3) }
        assertEquals(HealthStore.Vo2(day + 5_000, 44), store.latestVo2(Long.MAX_VALUE))
        assertEquals(HealthStore.Vo2(day + 1_800, 46, workout = day), store.latestVo2(day + 4_999))
        assertNull(store.latestVo2(day + 1_799))
    }

    @Test
    fun `every vo2 max comes once, the newest first, with the workout it is of`() {
        assertEquals(emptyList<HealthStore.Vo2>(), store.vo2s())
        store.putWorkout(workout(day), "band")
        store.putWorkout(workout(day + 90_000).copy(vo2max = null), "band")
        store.importBatch {
            // What Mi Fitness kept of that very workout: the same number, on the same day.
            it.vo2(day + 6_000, 46, 3)
            it.vo2(day + 5_000, 44, 3)
            it.vo2(day + 3 * 86_400, 46, 3)
        }
        val all = listOf(HealthStore.Vo2(day + 3 * 86_400, 46), HealthStore.Vo2(day + 5_000, 44), HealthStore.Vo2(day + 1_800, 46, workout = day))
        assertEquals(all, store.vo2s())
        // The latest one until a time is the first of them until then, or two screens would tell two numbers.
        assertEquals(all.drop(1), store.vo2s(before = day + 7_000))
        assertEquals(all[1], store.latestVo2(day + 7_000))
    }

    @Test
    fun `the phone's points go to the workout they were made in`() {
        fun point(ts: Long) = HealthStore.Point(ts, -23.5, -46.6, null, 4.0)
        store.putRoute(0, listOf(-61L, -60L, 0L, 1_860L, 1_861L).map { point(day + it) }, source = 1)
        store.putWorkout(workout(day), "band")
        store.putWorkout(workout(day + 50_000), "band")

        store.attachPhoneRoute(day, day + 1_800)
        store.attachPhoneRoute(day + 50_000, day + 51_800)

        assertEquals(listOf(-60L, 0L, 1_860L).map { point(day + it) }, store.route(day))
        assertEquals(2, store.route(0).size)
        assertTrue(store.workout(day)!!.phoneGps)
        assertFalse("it got no points", store.workout(day + 50_000)!!.phoneGps)

        store.putWorkout(workout(day), "band")
        assertTrue("reading the summary again keeps it", store.workout(day)!!.phoneGps)

        val track = listOf(HealthStore.Point(day + 5, 1.0, 2.0, 3.0, null))
        store.putRoute(day, track, source = 0)
        assertEquals("the band's own track wins", track, store.route(day))
        store.markPhoneGps(day + 50_000)
        assertTrue(store.workout(day + 50_000)!!.phoneGps)
    }

    @Test
    fun `recorded times include a deleted workout but not a deleted night`() {
        store.putWorkout(workout(day), "band")
        store.putSleep(sleep(day + 40_000, day + 50_000), emptyList(), "a")
        store.putSleep(sleep(day + 60_000, day + 70_000), emptyList(), "b")
        store.deleteWorkoutsRange(day, day)
        store.deleteSleepRange(day + 60_000, day + 60_000)
        assertEquals(setOf(day..day + 1_800, day + 40_000..day + 50_000), store.recordedSpans(day, day + 90_000).toSet())
        assertTrue("the ends are open", store.recordedSpans(day + 1_800, day + 40_000).isEmpty())
        assertTrue(store.workoutSpans(day, day + 90_000).isEmpty())
    }

    @Test
    fun `the minutes that may be active are the ones the band calls so, and where it says nothing the ones that moved or beat enough`() {
        fun at(minute: Int) = day + minute * 60L
        store.putMinutes(
            -10_800,
            listOf(
                MinuteSample(at(0), steps = 0, heartRate = 90, intensity = 3),
                MinuteSample(at(1), steps = 140, heartRate = 170, intensity = 7),
                MinuteSample(at(2), steps = 5, heartRate = 170, intensity = 4),
                MinuteSample(at(3), steps = 100),
                MinuteSample(at(4), steps = 99, heartRate = 115),
                MinuteSample(at(5), steps = 0, heartRate = 116),
                MinuteSample(at(6), steps = 120, intensity = 5),
                MinuteSample(at(7), steps = 120),
            ),
        )
        assertEquals(
            listOf(
                ActivityIntensity.Minute(at(0), 0, 90, 3), ActivityIntensity.Minute(at(2), 5, 170, 4), ActivityIntensity.Minute(at(3), 100, null),
                ActivityIntensity.Minute(at(5), 0, 116), ActivityIntensity.Minute(at(6), 120, null, 5),
            ).map { it to -10_800 },
            store.maybeActive(at(0), at(7), maxHeartRate = 180),
        )
        assertEquals("without a highest rate only the steps tell", listOf(at(0), at(2), at(3), at(6)), store.maybeActive(at(0), at(7), null).map { it.first.time })
    }

    @Test
    fun `every minute tells its light and its movement, also one that has neither`() {
        store.putMinutes(
            0,
            listOf(
                MinuteSample(day, light = 321, bodyMomentum = 1_900, heartRate = 60), MinuteSample(day + 60, light = 0, bodyMomentum = 0, steps = 12),
                MinuteSample(day + 120, steps = 0), MinuteSample(day + 180, light = 8, bodyMomentum = 3, heartRate = 0),
            ),
        )
        val all = listOf(
            LightMovement.Minute(day, 321, 1_900, pulse = true, steps = false), LightMovement.Minute(day + 60, 0, 0, pulse = false, steps = true),
            LightMovement.Minute(day + 120, 0, 0, pulse = false, steps = false), LightMovement.Minute(day + 180, 8, 3, pulse = false, steps = false),
        )
        assertEquals(all, store.lightMinutes(day, day + 181))
        assertEquals("the end is open", all.subList(1, 3), store.lightMinutes(day + 60, day + 180))
    }

    @Test
    fun `light or movement in any minute of a period says that they were measured in it`() {
        val minutes = listOf(MinuteSample(day, light = 5, bodyMomentum = 0), MinuteSample(day + 60, light = 0, bodyMomentum = 0, heartRate = 60), MinuteSample(day + 120, light = 0, bodyMomentum = 7))
        store.putMinutes(0, minutes)
        fun has(from: Int, to: Int) = store.hasLightOrMovement(day + from, day + to)
        assertEquals("light alone, movement alone, and what is beside them", listOf(true, true, false), listOf(has(0, 60), has(120, 180), has(60, 120)))
        assertFalse(store.hasLightOrMovement(day + 180, day + 86_400) || store.hasLightOrMovement(day - 86_400, day))
    }

    @Test
    fun `the readings a workout is suggested from say of each minute what the whole ones do`() {
        store.putMinutes(
            0,
            listOf(
                MinuteSample(day, steps = 110, distanceM = 80, activeKcal = 4, heartRate = 130), MinuteSample(day + 60, steps = 0), MinuteSample(day + 120, stress = 20),
                MinuteSample(day + 180, steps = 9),
            ),
        )
        assertEquals(
            listOf(WorkoutSuggestions.Reading(day, 110, 130, 80, 4), WorkoutSuggestions.Reading(day + 60, 0, null, null, null), WorkoutSuggestions.Reading(day + 120, null, null, null, null)),
            store.suggestionReadings(day, day + 180),
        )
        assertEquals(
            store.minutes(day, day + 181).map { WorkoutSuggestions.Reading(it.time, it.steps, it.hr, it.distance, it.activeKcal) },
            store.suggestionReadings(day, day + 181),
        )
    }

    @Test
    fun `heart rates alone skip minutes without one, and a workout's come only from its own`() {
        fun HeartRates.pairs() = times.zip(bpm.asIterable())
        store.putMinutes(0, listOf(MinuteSample(day, heartRate = 60), MinuteSample(day + 60, steps = 5), MinuteSample(day + 120, heartRate = 0), MinuteSample(day + 180, heartRate = 61)))
        assertEquals(listOf(day to 60, day + 180 to 61), store.minuteHeartRates(day, day + 181).pairs())
        assertEquals("the end is open", listOf(day to 60), store.minuteHeartRates(day, day + 180).pairs())

        store.putWorkout(workout(day + 1_000), "band")
        store.putSamples(day + 1_000, listOf(HealthStore.Sample(day + 1_000, 120, null, null), HealthStore.Sample(day + 1_001, null, null, null), HealthStore.Sample(day + 1_002, 122, null, null)))
        store.putSamples(day + 9_000, listOf(HealthStore.Sample(day + 1_003, 99, null, null)))
        assertEquals("samples without their workout are left out", listOf(day + 1_000 to 120, day + 1_002 to 122), store.workoutHeartRates(day, day + 2_000).pairs())
        assertEquals("a workout begun before still counts", listOf(day + 1_002 to 122), store.workoutHeartRates(day + 1_002, day + 2_000).pairs())
    }

    @Test
    fun `what is read after a workout tells how the heart settled, unless another workout had begun`() {
        val end = day + 1_800
        store.putWorkout(workout(day, end), "band")
        store.putSamples(day, List(1_800) { HealthStore.Sample(day + it, 150, null, null) })
        store.putSamples(day + 9_000, listOf(HealthStore.Sample(end + 60, 90, null, null)))
        store.putMinutes(0, listOf(MinuteSample(end, heartRate = 120), MinuteSample(end + 60, heartRate = 110)))
        val found = store.falls(store.workout(day)!!)
        assertEquals(HeartRateRecovery(150, HeartRateRecovery.Drop(30, exact = false), HeartRateRecovery.Drop(40, exact = false)), found.after)
        assertEquals("a steady effort has no rest", emptyList<PulseFalls.Rest>(), found.rests?.rests)
        assertNull("one reading a minute is no measure to compare by", found.drop)

        store.putWorkout(workout(end + 30), "band")
        assertNull(store.falls(store.workout(day)!!).after)
        assertEquals("what came before it stays", found.rests, store.falls(store.workout(day)!!).rests)
    }

    @Test
    fun `what the phone went on hearing after a workout tells its fall to the second`() {
        val end = day + 1_800
        store.putWorkout(workout(day, end), "band")
        store.putSamples(day, List(1_801) { HealthStore.Sample(day + it, 150, null, null) })
        store.putMinutes(0, listOf(MinuteSample(end, heartRate = 131), MinuteSample(end + 60, heartRate = 117)))
        store.putSamples(0, List(150) { HealthStore.Sample(end + 1 + it, 150 - (it + 1) / 4, null, null) })
        val found = store.falls(store.workout(day)!!)
        assertEquals(HeartRateRecovery(150, HeartRateRecovery.Drop(15, exact = true), HeartRateRecovery.Drop(30, exact = true)), found.after)
        assertEquals("so it can be held against other workouts", PulseDrop(15, 150, inRests = false), found.drop)
        assertEquals("the workout's own readings stay as they were", 1_801, store.workoutHeartRates(day, end + 200).size)
    }

    // --- other apps ---

    /** Health Connect keeps every copy an app wrote of a night, each with its own id: time asleep is the time, not the sum of the copies. */
    @Test
    fun `a night that another app wrote more than once is slept once`() {
        val zone = ZoneId.of("America/Sao_Paulo")
        val date = LocalDate.of(2026, 12, 6)
        val bed = date.minusDays(1).atTime(23, 0).atZone(zone).toEpochSecond()
        val hour = 3_600L
        fun night(id: String, from: Long, to: Long, deep: Double?, app: String = "com.xiaomi.wearable") =
            ExternalRow(id, "sleep", from, to, -10_800, (to - from) / 60.0, deep, null, app = app)
        store.putExternal(
            listOf(
                night("whole", bed, bed + 8 * hour, 96.0),
                // The same again, a piece of it, and the same night with its edges moved by an hour.
                night("again", bed, bed + 8 * hour, 96.0),
                night("piece", bed + hour, bed + 5 * hour, null),
                night("moved", bed + hour, bed + 9 * hour, 96.0),
                // A nap of the same day is more sleep, and so is what another app says of the night.
                night("nap", bed + 15 * hour, bed + 16 * hour, null),
                night("theirs", bed, bed + 7 * hour, null, "com.other"),
            ),
            1,
        )
        val told = store.externalDays(ExternalKinds.byKey("sleep")!!, date, date, zone).associateBy { it.app }
        // From 23:00 to 08:00 and the nap.
        assertEquals(10 * 60.0, told.getValue("com.xiaomi.wearable").value, 1e-6)
        assertEquals(96.0 + 96.0 / 8, told.getValue("com.xiaomi.wearable").second!!, 1e-6)
        assertEquals(7 * 60.0, told.getValue("com.other").value, 1e-6)
        assertEquals("all that was read stays kept", 6, store.external("sleep", 0, Long.MAX_VALUE).size)
    }

    /** The same copies that a night can have, of the steps, the energy and the workouts. Two glasses of water of one time are two glasses. */
    @Test
    fun `what another app wrote twice of the same time is added up once`() {
        val zone = ZoneId.of("America/Sao_Paulo")
        val date = LocalDate.of(2026, 12, 6)
        val noon = date.atTime(12, 0).atZone(zone).toEpochSecond()
        fun row(id: String, key: String, from: Long, to: Long, value: Double, value2: Double? = null, app: String = "com.xiaomi.wearable") =
            ExternalRow(id, key, from, to, -10_800, value, value2, null, app = app)
        fun day(key: String) = store.externalDays(ExternalKinds.byKey(key)!!, date, date, zone).associateBy { it.app }
        store.putExternal(
            listOf(
                row("walk", "steps", noon, noon + 600, 1_000.0),
                row("walk again", "steps", noon, noon + 600, 1_000.0),
                // Half of it is time already told, so half of its steps are left.
                row("on", "steps", noon + 300, noon + 900, 400.0),
                row("theirs", "steps", noon, noon + 600, 900.0, app = "com.other"),
                row("run", "exercise", noon, noon + 1_800, 30.0, 56.0),
                row("run again", "exercise", noon, noon + 1_800, 30.0, 56.0),
                row("glass", "water", noon, noon + 60, 250.0),
                row("another glass", "water", noon, noon + 60, 250.0),
            ),
            1,
        )
        assertEquals(1_200.0, day("steps").getValue("com.xiaomi.wearable").value, 1e-6)
        assertEquals(900.0, day("steps").getValue("com.other").value, 1e-6)
        day("exercise").values.single().let {
            assertEquals(30.0, it.value, 1e-6)
            assertEquals("the sport stays as it is", 56.0, it.second!!, 1e-6)
        }
        assertEquals(500.0, day("water").values.single().value, 1e-6)
        // Two amounts for one time: the larger, in the sum of the day and on the kind's own page, which reads them newest first.
        val kind = ExternalKinds.byKey("steps")!!
        store.putExternal(listOf(row("later", "steps", noon + 7_200, noon + 7_800, 1_000.0), row("later, more", "steps", noon + 7_200, noon + 7_800, 1_200.0)), 2)
        assertEquals(2_400.0, day("steps").getValue("com.xiaomi.wearable").value, 1e-6)
        val page = store.external("steps", 0, Long.MAX_VALUE).countedOnce(kind)
        assertEquals(2_400.0, page.filter { it.app == "com.xiaomi.wearable" }.sumOf { it.value }, 1e-6)
        assertEquals("all that was read stays kept", 5, store.external("steps", 0, Long.MAX_VALUE).count { it.app == "com.xiaomi.wearable" })
    }

    /** Time awake is already out of a record's minutes: what it repeats of another night's time takes none of the sleep it has elsewhere. */
    @Test
    fun `sleep after the time two records share is counted whole`() {
        val zone = ZoneId.of("America/Sao_Paulo")
        val date = LocalDate.of(2026, 12, 6)
        val bed = date.minusDays(1).atTime(23, 0).atZone(zone).toEpochSecond()
        val hour = 3_600L
        fun night(id: String, from: Long, to: Long, asleep: Double) = ExternalRow(id, "sleep", from, to, -10_800, asleep, null, null, app = "com.example")
        // The second, from 06:00 to 10:00, was awake until 09:00.
        store.putExternal(listOf(night("night", bed, bed + 8 * hour, 480.0), night("later", bed + 7 * hour, bed + 11 * hour, 60.0)), 1)
        assertEquals(540.0, store.externalDays(ExternalKinds.byKey("sleep")!!, date, date, zone).single().value, 1e-6)
    }

    /** The chart of a kind puts its records together one by one: the database has to come to the same, also where a clock changed or was another place's. */
    @Test
    fun `the days of each app are those that the chart of the kind has`() {
        val random = Random(29)
        val phones = listOf("America/Sao_Paulo", "Europe/Lisbon", "Australia/Lord_Howe", "Asia/Kathmandu").map(ZoneId::of)
        val last = LocalDate.of(2026, 11, 2)
        val first = last.minusDays(40)
        var changed = 0
        for (key in listOf("glucose", "steps", "resting_hr", "intensity", "sleep", "food")) for (phone in phones) {
            val kind = ExternalKinds.byKey(key)!!
            // All near midnight, where an hour amiss is a day amiss.
            val rows = List(400) { i ->
                val start = first.plusDays(random.nextLong(-3, 44)).atStartOfDay(phone).toEpochSecond() + random.nextLong(-14_400, 14_400)
                fun number() = random.nextDouble(500.0).takeIf { random.nextInt(3) > 0 }
                ExternalRow(
                    "$i", key, start, start + random.nextLong(36_000), listOf(null, null, -10_800, 20_700, 50_400, -43_200).random(random),
                    random.nextDouble(500.0), number(), number(), app = "com.app.${random.nextInt(3)}",
                )
            }
            changed += rows.count { it.tz == null && phone.rules.getOffset(Instant.ofEpochSecond(it.start)) != phone.rules.getOffset(Instant.ofEpochSecond(it.end)) }
            store.forgetExternal(key)
            store.putExternal(rows, 1)
            val told = store.externalDays(kind, first, last, phone).groupBy { it.app }
            assertEquals(rows.map { it.app }.toSet(), told.keys)
            for ((app, days) in told) {
                val readings = rows.filter { it.app == app }.countedOnce(kind).map { it to it.reading(key, phone) }
                fun chart(second: (ExternalRow) -> Double?) =
                    ExternalDays.points(readings.map { (row, reading) -> reading.copy(second = second(row)) }, last.toEpochDay(), 41, 1, kind.day).filterNotNull()
                val with2 = chart { it.value2 }
                val with3 = chart { it.value3 }
                val name = "$key of $app in $phone"
                assertEquals(name, with2.map { it.to }, days.map { it.day })
                assertEquals(name, days.map { day -> readings.filter { it.second.day == day.day }.maxOf { it.first.start } }, days.map { it.at })
                days.forEachIndexed { i, day ->
                    val expected = listOf(with2[i].value, with2[i].second, with3[i].second)
                    val found = listOf(day.value, day.second, day.third)
                    assertTrue("$name on ${day.day}: $expected, not $found", expected.zip(found).all { (a, b) -> a == b || a != null && b != null && abs(a - b) < 1e-6 })
                }
            }
        }
        assertTrue("records while the clock of the phone changed: $changed", changed > 5)
    }
}
