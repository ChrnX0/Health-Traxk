package club.touchtech.openmemeband.health

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.NightHeart
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.protocol.activity.SleepReading
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.WorkoutDetails
import club.touchtech.openmemeband.protocol.activity.WorkoutSample
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The health database on a real SQLite: re-reading the raw files, deleting for good, and upgrading. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthStoreTest {
    private lateinit var store: HealthStore
    private lateinit var ingest: HealthIngest

    @Before
    fun open() {
        java.io.File(RuntimeEnvironment.getApplication().filesDir, "sleep_marks.json").delete()
        SleepMarksStore.forgetCache()
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
        ingest = HealthIngest(store)
    }

    @After
    fun close() = store.close()

    // --- workouts confirmed from a suggestion ---

    private fun confirmed(start: Long, end: Long) = HealthStore.Workout(
        start = start, end = end, tz = 0, sport = 2, fileSubtype = 8, durationS = (end - start).toInt(), distanceM = 1500, kcal = 90,
        avgHr = 104, maxHr = 121, minHr = 88, steps = 2100, avgPaceS = 800, avgCadence = 110, ascentM = null, descentM = null, load = null, effect = null,
    )

    @Test
    fun `a confirmed workout survives a rebuild and can be taken back`() {
        assertTrue(store.addConfirmedWorkout(confirmed(1000, 2200)))
        assertFalse("overlaps the first", store.addConfirmedWorkout(confirmed(2000, 3000)))
        store.rebuild { }
        assertTrue(store.workout(1000)!!.confirmed)
        assertEquals(listOf(1000L..2200L), store.recordedSpans(0, 5000))
        assertTrue(store.removeConfirmedWorkout(1000))
        assertNull(store.workout(1000))
    }

    @Test
    fun `a workout from a file keeps its readings and route through a rebuild`() {
        val samples = listOf(HealthStore.Sample(1000, 100, 2.5, null), HealthStore.Sample(1060, 110, null, 80))
        val route = listOf(HealthStore.Point(1000, 1.0, 2.0, 5.0, null), HealthStore.Point(1060, 1.001, 2.0, null, null))
        assertTrue(store.addFileWorkout(confirmed(1000, 2200), samples, route))
        assertFalse(store.addFileWorkout(confirmed(2100, 3000), samples, route))
        store.rebuild { }
        assertTrue(store.workout(1000)!!.fromFile)
        assertEquals(samples, store.samples(1000))
        assertEquals(route, store.route(1000))
        assertEquals(listOf(1000L..2200L), store.workoutSpans(0, 1500))
        assertFalse("not a suggestion", store.removeConfirmedWorkout(1000))
    }

    @Test
    fun `taking back a confirmed workout never touches one from the band`() {
        sync(workoutSummary)
        val band = store.workouts().single()
        assertFalse(band.confirmed)
        assertFalse(store.removeConfirmedWorkout(band.start))
        assertFalse(store.addConfirmedWorkout(confirmed(band.start + 60, band.end)))
        assertEquals(band, store.workouts().single())
    }

    @Test
    fun `the band's own recording takes the place of the same workout confirmed by hand`() {
        val elsewhere = confirmed(workoutStart - 86_400, workoutStart - 84_000)
        assertTrue(store.addConfirmedWorkout(elsewhere))
        assertTrue(store.addConfirmedWorkout(confirmed(workoutStart + 60, workoutStart + 3_500)))
        sync(workoutSummary)
        assertEquals(listOf(workoutStart, elsewhere.start), store.workouts().map { it.start })
        assertFalse(store.workouts().first().confirmed)
    }

    @Test
    fun `the band's own recording takes in the same workout from a file, route and all`() {
        val route = listOf(HealthStore.Point(workoutStart + 60, 1.0, 2.0, 5.0, null), HealthStore.Point(workoutStart + 120, 1.001, 2.0, null, null))
        val samples = listOf(HealthStore.Sample(workoutStart + 60, 100, 2.5, null))
        assertTrue(store.addFileWorkout(confirmed(workoutStart + 60, workoutStart + 3_500), samples, route))
        sync(workoutSummary)
        val one = store.workouts().single()
        assertEquals(workoutStart, one.start)
        assertFalse(one.fromFile)
        assertEquals(route, store.route(workoutStart))
        assertEquals("until the band sends its own", samples, store.samples(workoutStart))
        reread()
        assertEquals(one, store.workouts().single())
        assertEquals(route, store.route(workoutStart))
        store.putBandSamples(workoutStart, listOf(HealthStore.Sample(workoutStart, 90, null, null), HealthStore.Sample(workoutStart + 90, 95, null, null)))
        assertEquals(listOf(90, 95), store.samples(workoutStart).map { it.hr })
    }

    @Test
    fun `an imported workout and the band's record of it count once`() {
        store.importBatch { it.workout(importedWorkout(workoutStart - 5).copy(end = workoutStart + 3_590, vo2max = 47, avgHr = 1)) }
        sync(workoutSummary)
        val one = store.workouts().single()
        assertFalse(one.imported)
        assertEquals("the import knew it, the band didn't say", 47, one.vo2max)
        assertTrue("the band's own figure stays", one.avgHr != 1)
    }

    @Test
    fun `workouts stored twice by an earlier version are joined`() {
        sync(workoutSummary)
        val band = store.workouts().single()
        val other = importedWorkout(workoutStart + 7_200)
        store.putWorkout(importedWorkout(workoutStart + 5).copy(end = band.end), HealthStore.IMPORT_FILE)
        store.putWorkout(confirmed(workoutStart + 9, band.end), HealthStore.TRACK_FILE)
        store.putWorkout(other, HealthStore.IMPORT_FILE)
        assertEquals(2, store.joinWorkoutTwins())
        assertEquals(listOf(other.start, workoutStart), store.workouts().map { it.start })
        assertEquals(band.avgHr, store.workout(workoutStart)!!.avgHr)
        assertTrue("still tied to its file", store.workoutSummaryFile(workoutStart) != null)
        assertEquals(0, store.joinWorkoutTwins())
    }

    @Test
    fun `a partial day from the band leaves the larger imported count`() {
        val midnight = 1_795_132_800L
        fun day() = store.summary(midnight, midnight + 86_400)!!
        fun import() = store.importBatch { w -> w.day(midnight, 0, List(13) { listOf(8_000, 310).getOrNull(it) }) }
        import()
        store.putSummary(DailySummary(midnight, 0, steps = 1_200, activeKcal = 20), midnight + 40_000)
        assertEquals(8_000 to 310, day().steps to day().activeKcal)
        store.putSummary(DailySummary(midnight, 0, steps = 1_500, activeKcal = 25), midnight + 50_000)
        assertEquals(8_000 to 310, day().steps to day().activeKcal)
        store.putSummary(DailySummary(midnight, 0, steps = 9_100, activeKcal = 330), midnight + 80_000)
        assertEquals("the band went past it", 9_100 to 330, day().steps to day().activeKcal)
    }

    // --- long histories ---

    @Test
    fun `every stored workout is listed`() {
        store.importBatch { w -> repeat(130) { w.workout(importedWorkout(1_600_000_000L + it * 86_400L)) } }
        assertEquals(130, store.workouts().size)
        assertEquals(5, store.workouts(5).size)
    }

    @Test
    fun `a period finds its workouts however many came after`() {
        val first = 1_600_000_000L
        store.importBatch { w -> repeat(130) { w.workout(importedWorkout(first + it * 86_400L)) } }
        assertEquals(listOf(first + 86_400, first), store.workoutsIn(first, first + 2 * 86_400).map { it.start })
        assertEquals("one that began before still counts", 1, store.workoutsIn(first + 60, first + 120).size)
        assertEquals("the end is open", 0, store.workoutsIn(first - 60, first).size)
        assertEquals(0, store.workoutsIn(first + 1_800, first + 1_860).size)
    }

    @Test
    fun `two changes in the same instant are two changes`() {
        val before = store.changes.value
        repeat(50) { store.notifyChanged() }
        assertEquals(before + 50, store.changes.value)
    }

    // --- the band's files (synthetic, from the :protocol parser tests) ---

    private fun hex(s: String) = s.split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

    private fun withCrc(body: ByteArray): ByteArray {
        val crc = CRC32().apply { update(body) }.value
        return body + ByteArray(4) { (crc shr (8 * it)).toByte() }
    }

    /** One night, 1795212600 to 1795239000, score 82. */
    private val night = ActivityFile.parse(
        hex(
            """
            38 C5 00 6B 04 02 0C 00 FF FF 52 50 55 01 02 B3 01 38 C5 00 6B 58 2C 01 6B 4B 14 01 5F 00 0E 01
            46 00 05 00 52 38 C5 00 6B 03 40 CC 00 6B 02 F8 D7 00 6B 03 B0 E3 00 6B 04 B8 EA 00 6B 03 20 FB
            00 6B 02 AC 05 01 6B 05 D8 06 01 6B 03 40 17 01 6B 04 A0 20 01 6B 03 58 2C 01 6B 05 D2 37 BA D4
            """,
        ),
    )
    private val nightStart = 1795212600L

    private val workoutSummary = ActivityFile.parse(
        hex(
            """
            78 48 01 6B 04 06 DD 00 F7 FF FF 5F FB 90 80 06 00 78 48 01 6B 05 57 01 6B 8D 0E 00 00 10 0E 00
            00 B6 4E 00 00 62 02 08 02 5F 00 00 00 A4 01 00 00 33 33 A1 41 CD CC 18 42 8A AB 5C 00 80 38 43
            00 00 33 43 33 33 51 42 9A 99 C1 42 00 00 F8 41 66 66 46 40 03 9A 99 99 3F 01 00 00 00 1C 00 00
            78 00 00 00 84 03 00 00 DC 05 00 00 20 03 00 00 95 01 00 00 10 0E 00 00 F4 01 20 4E 00 00 00 00
            00 00 00 60 00 02 00 00 00 00 00 00 00 00 00 00 00 00 00 00 06 00 00 00 00 00 E1 51 F0 EA
            """,
        ),
    )
    private val workoutStart = workoutSummary.id.timestamp

    /** Two minutes from 1795161600: 85 steps, HR 98, SpO₂ 97, no stress; then 0 steps, HR 142, stress 38, no SpO₂. */
    private val details = ActivityFile.parse(
        hex(
            "00 FE FF 6A 04 04 00 00 BE 0C CC FC C8 C0 55 00 43 3E 00 62 47 02 11 61 FF 00 00 0C 00 00 40 00 00 00 8E 46 81 06 00 26 " +
                "4B 34 12 00 00 19 47 28 05",
        ),
    )
    private val minute = 1795161600L

    /** An all-day sleep file holding a 90-minute session at each of [starts]. */
    private fun allDay(vararg starts: Long): ActivityFile {
        val body = ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            write(0xF0); write(1)
            le(starts.first(), 4); le(starts.last() + 5_400, 4); write(80)
            le(60, 2); le(3, 2); le(starts.first(), 4); write(60); write(58); write(0)
            starts.forEach {
                write(hex("FB FA FC FF 11")); le(it, 8); write(0); write(0x11); write(0); write(4)
                write(hex("10 1E 20 3C"))
            }
        }.toByteArray()
        return ActivityFile.parse(withCrc(hex("38 C5 00 6B 04 04 20 00") + body))
    }

    /** What a sync does with a file. */
    private fun sync(vararg files: ActivityFile) = files.forEach { store.putRaw(it); ingest.ingest(it) }

    private fun reread() = store.rebuild(ingest::ingest)

    private fun importedSleep(start: Long, end: Long = start + 8 * 3600) = HealthStore.Sleep(
        start, end, -10_800, 60, 300, 90, 10, 77, 55, 96, nap = false, source = MiFitnessExport.SLEEP_SOURCE,
    )

    private fun importedWorkout(start: Long) = HealthStore.Workout(
        start, start + 1_800, -10_800, 1, 0, 1_800, 5_000, 300, 140, 170, 90, 6_000, null, null, null, null, 50, null,
    )

    private fun sleeps() = store.sleeps(0, Long.MAX_VALUE)

    private fun rows(table: String): List<Map<String, String?>> = store.readableDatabase.rawQuery("SELECT * FROM $table ORDER BY 1, 2", null).use { c ->
        fun text(i: Int) = if (c.getType(i) == Cursor.FIELD_TYPE_BLOB) c.getBlob(i).contentToString() else c.getString(i)
        buildList { while (c.moveToNext()) add((0 until c.columnCount).associate { c.getColumnName(it) to text(it) }) }
    }

    private val derived = listOf("minutes", "summaries", "manual", "sleep", "sleep_stages", "workouts", "workout_samples", "route", "vo2max", "hrv", "breathing")

    private fun day(values: Int) = List<Int?>(13) { values + it }

    // --- reading the files again ---

    @Test
    fun `reading again keeps imported history that has no raw file`() {
        val old = minute - 400 * 86_400L
        store.importBatch { w ->
            w.minute(old, -10_800, 40, 30, 2, 71, 95, 20)
            w.day(old, -10_800, day(100))
            w.dayTraining(old, -10_800, List(9) { 10 + it })
            w.manual(old, ManualKind.SPO2, 97)
            w.vo2(old, 44, 3)
            w.workout(importedWorkout(old + 3_600))
            w.sleep(importedSleep(old + 40_000), listOf(HealthStore.Stage(old + 40_000, old + 41_000, SleepStage.DEEP)))
        }
        sync(night, workoutSummary, details)
        val before = derived.associateWith(::rows)

        assertEquals(3, reread())

        derived.forEach { assertEquals(it, before[it], rows(it)) }
        assertTrue(sleeps().any { it.imported && it.start == old + 40_000 })
        assertEquals(1, store.stages(old + 40_000).size)
    }

    @Test
    fun `only exported minute files expire and their readings stay`() {
        sync(night, workoutSummary, details)
        val before = derived.associateWith(::rows)
        val later = minute + 400 * 86_400L

        assertEquals("still to be exported", 0, store.deleteSpentRawFiles(later))
        store.acknowledgeHealthExport(store.pendingHealthExport().sequence)
        assertEquals("newer than the period", 0, store.countSpentRawFiles(details.id.timestamp))
        assertEquals(1, store.countSpentRawFiles(later))
        assertEquals(1, store.deleteSpentRawFiles(later))
        assertEquals(2, store.counts()["raw_files"])

        reread()
        derived.forEach { assertEquals(it, before[it], rows(it)) }
    }

    @Test
    fun `reading again twice changes nothing more`() {
        store.importBatch { it.sleep(importedSleep(nightStart - 86_400 * 3), emptyList()) }
        sync(night, workoutSummary, details)
        reread()
        val once = derived.associateWith(::rows)
        reread()
        derived.forEach { assertEquals(it, once[it], rows(it)) }
    }

    @Test
    fun `reading again keeps what an import filled in on a minute the band also has`() {
        sync(details)
        store.importBatch { it.minute(minute, 0, 200, null, null, 60, 90, 33) }

        reread()

        val m = store.minutes(minute, minute + 60).single()
        assertEquals("the larger count", 200, m.steps)
        assertEquals("the band's own reading wins", 98, m.hr)
        assertEquals(33, m.stress)
        assertEquals(HealthStore.ReadingOrigin.MI_FITNESS, m.stressOrigin)
        assertEquals(HealthStore.ReadingOrigin.BAND, m.hrOrigin)
    }

    @Test
    fun `a corrected parser can still drop a reading the band sent`() {
        sync(details)
        store.rebuild { store.putMinutes(0, listOf(MinuteSample(minute, steps = 85))) }
        assertNull(store.minutes(minute, minute + 60).single().hr)
    }

    @Test
    fun `reading the files again keeps the hours on foot apart from an import's count`() {
        fun hours(imported: Int, band: Int): Int {
            store.importBatch { it.day(minute, 0, List(13) { i -> if (i == 12) (1 shl imported) - 1 else null }) }
            store.rebuild { store.putSummary(DailySummary(minute, 0, standingMask = band), minute + 100) }
            return store.summary(minute, minute + 1)!!.standingHours!!
        }
        store.putRaw(details)
        assertEquals(6, hours(imported = 6, band = 0b111 shl 9))
        assertEquals(8, hours(imported = 6, band = 0xFF shl 9))
    }

    @Test
    fun `reading again keeps a day's total from before a band reset`() {
        val day = DailySummary(minute, 0, steps = 3_000, activeKcal = 300, totalKcal = 900)
        val afterReset = day.copy(steps = 200, activeKcal = 20)
        store.putRaw(details)
        store.putSummary(day, minute + 40_000)
        store.putSummary(afterReset, minute + 50_000)
        val before = store.summary(minute, minute + 1)!!
        assertEquals(3_200, before.steps)

        // Only the band's last copy of the day is left as a raw file.
        store.rebuild { store.putSummary(afterReset, minute + 50_000) }

        assertEquals(before, store.summary(minute, minute + 1))
        store.putSummary(afterReset.copy(steps = 500, activeKcal = 50), minute + 60_000)
        assertEquals("the next sync still adds to the total", 3_500, store.summary(minute, minute + 1)!!.steps)
    }

    @Test
    fun `every summary column survives reading again`() {
        sync(details)
        store.importBatch { it.day(minute, 0, day(100)) }
        val columns = rows("summaries").single().keys - setOf("ts", "tz")
        columns.forEachIndexed { i, c -> store.writableDatabase.execSQL("UPDATE summaries SET $c = ${i + 1}") }
        val before = rows("summaries")

        store.rebuild { store.putSummary(DailySummary(minute, 0), minute + 100) }

        // updated_at says when the band's copy came, so the rebuilt one is right.
        assertEquals(before.map { it - "updated_at" }, rows("summaries").map { it - "updated_at" })
    }

    @Test
    fun `reading again keeps an imported score on a night the band left unscored`() {
        sync(allDay(nightStart))
        assertNull(sleeps().single().score)
        store.importBatch { it.sleepScore(nightStart, 71) }
        reread()
        assertEquals(71, sleeps().single().score)
    }

    @Test
    fun `reading again keeps the phone's own route points`() {
        store.putRoute(0, listOf(HealthStore.Point(5, 1.0, 2.0, null, null)), source = 1)
        store.putRoute(workoutStart, listOf(HealthStore.Point(6, 1.0, 2.0, null, null)), source = 0)
        val before = rows("route")
        reread()
        assertEquals(before, rows("route"))
    }

    @Test
    fun `a failure while reading again changes nothing`() {
        store.importBatch { it.sleep(importedSleep(nightStart - 86_400 * 3), emptyList()) }
        sync(night, details)
        val before = (derived + "raw_files").associateWith(::rows)

        assertThrows(IllegalStateException::class.java) { store.rebuild { error("interrupted") } }
        // A failed nested transaction makes SQLiteDatabase roll everything back without throwing.
        assertThrows(IllegalStateException::class.java) {
            store.rebuild { runCatching { store.importBatch { error("bad row") } } }
        }

        (derived + "raw_files").forEach { assertEquals(it, before[it], rows(it)) }
        assertEquals("a later try works", 2, reread())
    }

    // --- syncing over an import ---

    @Test
    fun `a sync does not blank out what an import filled in`() {
        store.importBatch { it.minute(minute, 0, 10, null, null, 60, 90, 33) }
        sync(details)
        val m = store.minutes(minute, minute + 60).single()
        assertEquals(85, m.steps)
        assertEquals(98, m.hr)
        assertEquals(HealthStore.ReadingOrigin.BAND, m.hrOrigin)
        assertEquals(33, m.stress)
        assertEquals(HealthStore.ReadingOrigin.MI_FITNESS, m.stressOrigin)
    }

    // --- deleting ---

    @Test
    fun `a deleted night stays deleted after reading again and after the band sends it again`() {
        sync(night)
        assertEquals(1, store.pendingHealthExportCount())

        assertEquals(1, store.deleteSleepRange(nightStart, nightStart))

        assertTrue(rows("raw_files").isEmpty())
        assertEquals(0, store.pendingHealthExportCount())
        reread()
        assertTrue(sleeps().isEmpty())
        sync(night)
        assertTrue(sleeps().isEmpty())
        assertTrue(rows("sleep_stages").isEmpty())
        assertTrue("the raw file isn't kept either", rows("raw_files").isEmpty())
    }

    @Test
    fun `deleting one night keeps the file for the other one in it`() {
        val nap = nightStart + 12 * 3600
        val file = allDay(nightStart, nap)
        sync(file)
        assertEquals(2, sleeps().size)

        assertEquals(1, store.deleteSleepRange(nightStart, nightStart + 60))

        assertNotNull(store.receivedAt(file.id))
        reread()
        assertEquals(listOf(nap), sleeps().map { it.start })
        assertEquals("nothing left there to delete", 0, store.deleteSleepRange(nightStart, nightStart + 60))

        assertEquals(1, store.deleteSleepRange(nap, nap))
        assertNull(store.receivedAt(file.id))
    }

    @Test
    fun `a night deleted before a later one in the same file grows lets the later one in`() {
        sync(allDay(nightStart))
        store.deleteSleepRange(nightStart, nightStart)
        val nap = nightStart + 12 * 3600
        sync(allDay(nightStart, nap))
        assertEquals(listOf(nap), sleeps().map { it.start })
    }

    @Test
    fun `deleting removes both files of a night and its hrv`() {
        sync(allDay(nightStart), night)
        store.putHrv(HealthStore.Hrv(nightStart + 120, nightStart + 5_000, 0, 40.0, 5, 5), night.id.key())
        store.deleteSleepRange(nightStart - 60, nightStart + 60)
        assertTrue(rows("raw_files").isEmpty())
        assertTrue(rows("hrv").isEmpty())
        store.putHrv(HealthStore.Hrv(nightStart + 120, nightStart + 5_000, 0, 40.0, 5, 5), night.id.key())
        assertTrue("a backfill doesn't bring it back", rows("hrv").isEmpty())
        store.putBreathing(HealthStore.Breathing(nightStart + 120, nightStart + 5_000, 0, 14.5, 12, 18, 9), night.id.key())
        assertTrue("nor its breathing", rows("breathing").isEmpty())
    }

    @Test
    fun `deleting again clears a night whose raw file an older version left behind`() {
        sync(night)
        store.writableDatabase.execSQL("DELETE FROM sleep")
        assertEquals(1, store.deleteSleepRange(0, nightStart + 86_400))
        assertTrue(rows("raw_files").isEmpty())
    }

    @Test
    fun `an import can bring a deleted night back and reading again keeps it`() {
        sync(night)
        store.deleteSleepRange(nightStart, nightStart)
        store.importBatch { it.sleep(importedSleep(nightStart), emptyList()) }
        reread()
        assertTrue(sleeps().single().imported)
    }

    @Test
    fun `a deleted workout stays deleted with its raw files`() {
        val other = importedWorkout(workoutStart - 86_400)
        store.importBatch { it.workout(other) }
        sync(workoutSummary, night)
        store.putSamples(workoutStart, listOf(HealthStore.Sample(workoutStart, 120, null, null)))
        store.putRoute(workoutStart, listOf(HealthStore.Point(workoutStart, 1.0, 2.0, null, null)), source = 1)
        store.putRoute(0, listOf(HealthStore.Point(5, 1.0, 2.0, null, null)), source = 1)

        assertEquals(1, store.deleteWorkoutsRange(workoutStart - 60, workoutStart + 60))

        reread()
        sync(workoutSummary)
        assertEquals(listOf(other.start), store.workouts().map { it.start })
        assertNull(store.receivedAt(workoutSummary.id))
        assertNotNull("other files stay", store.receivedAt(night.id))
        assertTrue(store.samples(workoutStart).isEmpty())
        assertTrue(store.route(workoutStart).isEmpty())
        assertEquals("points still waiting for a workout stay", 1, store.route(0).size)
    }

    @Test
    fun `deleting everything leaves points waiting for a workout`() {
        store.putRoute(0, listOf(HealthStore.Point(5, 1.0, 2.0, null, null)), source = 1)
        sync(workoutSummary)
        store.deleteWorkoutsRange(0, workoutStart + 86_400)
        assertTrue(store.workouts().isEmpty())
        assertEquals(1, rows("route").size)
    }

    // --- upgrading an installed app ---

    @Test
    fun `upgrading from schema 6 keeps every row and can delete`() {
        store.importBatch { w ->
            w.minute(minute - 86_400, 0, 40, 30, 2, 71, 95, 20)
            w.day(minute - 86_400, 0, day(100))
            w.sleep(importedSleep(nightStart - 86_400 * 3), emptyList())
            w.workout(importedWorkout(minute - 86_400))
        }
        sync(night, workoutSummary, details)
        val tables = derived + listOf("raw_files", "health_export_pending")
        val before = tables.associateWith(::rows)
        val path = store.writableDatabase.path
        store.close()
        // Without what schemas 7, 9 and 10 added the file is what version 6 wrote.
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE deleted_records")
            listOf("external_records", "external_reads", "health_sent").forEach { t -> it.execSQL("DROP TABLE $t") }
            it.execSQL("ALTER TABLE minutes RENAME TO newer")
            it.execSQL(
                "CREATE TABLE minutes (ts INTEGER PRIMARY KEY, tz INTEGER, steps INTEGER, distance INTEGER, active_kcal INTEGER, " +
                    "total_kcal INTEGER, hr INTEGER, spo2 INTEGER, stress INTEGER, energy INTEGER, intensity INTEGER, abnormal INTEGER, " +
                    "hr_origin INTEGER NOT NULL DEFAULT 0, spo2_origin INTEGER NOT NULL DEFAULT 0, stress_origin INTEGER NOT NULL DEFAULT 0)",
            )
            it.execSQL(
                "INSERT INTO minutes SELECT ts, tz, steps, distance, active_kcal, total_kcal, hr, spo2, stress, energy, intensity, abnormal, " +
                    "hr_origin, spo2_origin, stress_origin FROM newer",
            )
            it.execSQL("DROP TABLE newer")
            it.version = 6
        }

        store = HealthStore(RuntimeEnvironment.getApplication())
        ingest = HealthIngest(store)

        store.fillDropped()

        tables.forEach { assertEquals(it, before[it], rows(it)) }
        assertEquals(HealthStore.SCHEMA_VERSION, store.readableDatabase.version)
        assertFalse(store.isWorkoutDeleted(workoutStart))
        assertEquals(1, store.deleteWorkoutsRange(workoutStart, workoutStart))
        assertTrue(store.isWorkoutDeleted(workoutStart))
    }

    /** Every column of every table as SQLite sees it; the order may differ between an upgraded and a new database. */
    private fun schema(): Map<String, Set<String>> = store.readableDatabase.rawQuery(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata'", null,
    ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }.associateWith { table ->
        store.readableDatabase.rawQuery("PRAGMA table_info($table)", null).use { c ->
            buildSet { while (c.moveToNext()) add((1 until c.columnCount).joinToString { c.getString(it) ?: "null" }) }
        }
    }

    @Test
    fun `a database as version 1 wrote it ends like a new one, whole, and can be read again`() {
        sync(night, workoutSummary, details)
        val fresh = schema()
        val before = derived.associateWith(::rows)
        val path = store.writableDatabase.path
        store.close()
        // The tables of version 1: without what each later version added.
        val later = mapOf(
            "minutes" to setOf(
                "hr_origin", "spo2_origin", "stress_origin", "light", "body_momentum", "activity_type", "sport_type", "energy_state", "energy_change",
                "hr_before_abnormal",
            ),
            "manual" to setOf("origin"),
            "summaries" to setOf(
                "recovery_hours", "updated_at", "load_level", "vitality_low", "vitality_medium", "vitality_high", "vitality_suggest_type",
                "vitality_suggest_min", "fitness_status", "fitness_level", "fatigue_level", "training_stress", "steps_offset", "steps_band", "kcal_offset", "kcal_band",
            ),
            "workouts" to setOf(
                "vo2_max", "vo2_max_level", "recovery_hours", "anaerobic_effect", "aerobic_level", "anaerobic_level", "load_level", "vitality_gain",
            ),
        )
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            listOf("vo2max", "hrv", "breathing", "deleted_records", "health_export_pending", "external_records", "external_reads", "health_sent").forEach { db.execSQL("DROP TABLE $it") }
            later.forEach { (table, added) ->
                val columns = db.rawQuery("PRAGMA table_info($table)", null).use { c ->
                    buildList {
                        while (c.moveToNext()) {
                            val key = if (c.getInt(5) > 0 && table != "manual") " PRIMARY KEY" else ""
                            add(c.getString(1) to c.getString(2) + key + (c.getString(4)?.let { " DEFAULT $it" } ?: ""))
                        }
                    }
                }.filter { it.first !in added }
                db.execSQL("ALTER TABLE $table RENAME TO newer")
                val key = if (table == "manual") ", PRIMARY KEY (ts, kind)" else ""
                db.execSQL("CREATE TABLE $table (${columns.joinToString { "${it.first} ${it.second}" }}$key)")
                db.execSQL("INSERT INTO $table SELECT ${columns.joinToString { it.first }} FROM newer")
                db.execSQL("DROP TABLE newer")
            }
            db.version = 1
        }

        store = HealthStore(RuntimeEnvironment.getApplication())
        ingest = HealthIngest(store)

        val upgraded = schema()
        assertEquals(fresh.keys, upgraded.keys)
        fresh.forEach { (table, columns) -> assertEquals(table, columns, upgraded[table]) }
        (derived - listOf("hrv", "breathing")).forEach { table ->
            fun old(rows: List<Map<String, String?>>) = rows.map { it - later[table].orEmpty() }
            assertEquals(table, old(before.getValue(table)), old(rows(table)))
        }
        reread()
        derived.forEach { assertEquals(it, before[it], rows(it).map { row -> before.getValue(it).first().keys.associateWith(row::get) }) }
        assertEquals(1, store.deleteSleepRange(nightStart, nightStart))
    }

    @Test
    fun `an upgraded store fills the fields older versions dropped and nothing else`() {
        val full = MinuteSample(
            minute, steps = 10, light = 300, bodyMomentum = 5, activityType = 2, sportType = 7, energyState = 1, energyChange = -3, hrBeforeAbnormal = 120,
        )
        store.putMinutes(0, listOf(full))
        fun extras(at: Long) = rows("minutes").single { it["ts"] == at.toString() }.filterKeys { it in EXTRA_COLUMNS }
        assertEquals(listOf("300", "5", "2", "7", "1", "-3", "120"), EXTRA_COLUMNS.map { extras(minute)[it] })

        sync(details)
        val whole = rows("minutes")
        assertTrue("the file has some of them", whole.last().filterKeys { it in EXTRA_COLUMNS }.values.any { it != null })
        // What version 8 kept of the same file, with a minute the user no longer has and one changed by an import.
        store.writableDatabase.execSQL("UPDATE minutes SET ${EXTRA_COLUMNS.joinToString { "$it = NULL" }}, steps = 999")
        store.writableDatabase.execSQL("DELETE FROM minutes WHERE ts = $minute")

        assertEquals(1 to 0, store.fillDropped())

        assertEquals(listOf(whole.last() + ("steps" to "999")), rows("minutes"))
        assertEquals("again changes nothing", 1 to 0, store.fillDropped())
        reread()
        assertEquals(whole.last().filterKeys { it in EXTRA_COLUMNS }, extras(minute + 60))
    }

    @Test
    fun `a stored run gets its speed and a deleted one stays gone`() {
        val run = importedWorkout(workoutStart).copy(imported = false)
        store.putBandWorkout(run, "f")
        store.putSamples(workoutStart, List(3) { HealthStore.Sample(workoutStart + it, 140, if (it == 2) 9.0 else null, 170) })
        val filled = WorkoutDetails(listOf(List(3) { WorkoutSample(workoutStart + it, 140, 3.0, 170, null, it * 3.0) }))
        assertEquals(2, store.backfillSpeed(workoutStart, filled))
        assertEquals(listOf(3.0, 3.0, 9.0), store.samples(workoutStart).map { it.speed })
        store.deleteWorkoutsRange(workoutStart, workoutStart)
        assertEquals(0, store.backfillSpeed(workoutStart, filled))
        assertTrue(store.samples(workoutStart).isEmpty())
    }

    @Test
    fun `the drop of a night leaves out the workout of the day before`() {
        val sleepStart = minute + 20 * 3600
        val from = sleepStart - NightHeart.DAY_S
        store.putMinutes(0, List(960) { MinuteSample(from + it * 60, heartRate = if (it in 100..159) 170 else 80) })
        store.putBandWorkout(importedWorkout(from + 100 * 60).copy(end = from + 160 * 60, imported = false), "f")
        val night = List(480) { SleepReading(sleepStart + it * 60, 60) }
        assertEquals(25.0, store.nightHeart(sleepStart, night)!!.dropPercent!!, 0.01)
    }

    // --- the user's corrections ---

    @Test
    fun `a hidden sleep leaves every reading and comes back as it was`() {
        val nap = HealthStore.Sleep(1000, 9000, 0, 10, 20, 5, 0, null, 60, null, nap = false)
        val night = nap.copy(start = 50_000, end = 80_000)
        store.putSleep(nap, emptyList(), "a")
        store.putSleep(night, emptyList(), "b")
        store.putHrv(HealthStore.Hrv(1000, 9000, 0, 40.0, 10, 9), "a")
        store.putBreathing(HealthStore.Breathing(1000, 9000, 0, 15.0, 13, 18, 6), "a")
        assertTrue(store.hiddenBreathing(0, 100_000).isEmpty())
        val before = store.sleeps(0, 100_000)
        assertEquals(2, before.size)

        val app = RuntimeEnvironment.getApplication()
        SleepMarksStore.set(app, 1000, 9000, SleepMarks.Kind.HIDDEN)
        assertEquals(listOf(50_000L), store.sleeps(0, 100_000).map { it.start })
        assertEquals(listOf(1000L), store.hiddenSleeps().map { it.start })
        assertTrue(store.hrv(0, 100_000).isEmpty())
        assertEquals(1, store.hiddenHrv(0, 100_000).size)
        assertEquals(1, store.hiddenBreathing(0, 100_000).size)

        SleepMarksStore.set(app, 1000, 9000, SleepMarks.Kind.NAP)
        assertTrue(store.sleeps(0, 10_000).single().nap)
        assertEquals(1, store.hrv(0, 100_000).size)

        SleepMarksStore.set(app, 1000, 9000, null)
        assertEquals(before, store.sleeps(0, 100_000))
        assertTrue(store.hiddenSleeps().isEmpty())
    }

    @Test
    fun `the last measurement of each kind is found, and an empty store has none`() {
        assertTrue(store.lastMeasured().isEmpty())
        store.putSleep(HealthStore.Sleep(1000, 9000, 0, 10, 20, 5, 0, null, 60, null, nap = false), emptyList(), "a")
        store.putHrv(HealthStore.Hrv(1000, 9000, 0, 40.0, 10, 9), "a")
        assertEquals(mapOf(HealthStore.Measured.SLEEP to 9000L, HealthStore.Measured.HRV to 9000L), store.lastMeasured())
    }
}
