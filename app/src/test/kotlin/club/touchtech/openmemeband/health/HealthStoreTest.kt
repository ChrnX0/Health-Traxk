package club.touchtech.openmemeband.health

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.NightHeart
import club.touchtech.openmemeband.protocol.activity.NightMotion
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

    // --- workouts the phone recorded ---

    private val route = listOf(HealthStore.Point(1000, 1.0, 2.0, 5.0, null), HealthStore.Point(1060, 1.001, 2.0, null, null))
    private val samples = listOf(HealthStore.Sample(1000, 100, 2.5, null), HealthStore.Sample(1060, 110, null, 80))

    @Test
    fun `a workout the phone recorded keeps what was stored while it ran, through a rebuild too`() {
        store.putSamples(1000, samples)
        store.putRoute(1000, route, source = 1)
        store.putPhoneWorkout(confirmed(1000, 2200))
        store.rebuild { }
        val w = store.workout(1000)!!
        assertTrue(w.fromPhone)
        assertFalse(w.fromBand || w.confirmed || w.fromFile || w.imported)
        assertTrue(w.phoneGps)
        assertEquals(samples, store.samples(1000))
        assertEquals(route, store.route(1000))
        assertFalse("not a suggestion", store.removeConfirmedWorkout(1000))
    }

    @Test
    fun `without a route it has no GPS`() {
        store.putPhoneWorkout(confirmed(1000, 2200))
        assertFalse(store.workout(1000)!!.phoneGps)
    }

    @Test
    fun `it is news for whoever follows the data`() {
        val before = store.changes.value
        store.putPhoneWorkout(confirmed(1000, 2200))
        assertTrue(store.changes.value > before)
    }

    @Test
    fun `it takes the place of a suggestion confirmed for the same time, and of no other`() {
        store.addConfirmedWorkout(confirmed(1100, 1700))
        store.addConfirmedWorkout(confirmed(2200, 3000))
        store.putPhoneWorkout(confirmed(1000, 2200))
        assertEquals(listOf(2200L, 1000L), store.workouts().map { it.start })
    }

    @Test
    fun `should the band have recorded it too, its record takes it in, whichever came first`() {
        fun phone(start: Long) {
            store.putSamples(start, listOf(HealthStore.Sample(start, 100, 2.5, null)))
            store.putRoute(start, listOf(HealthStore.Point(start, 1.0, 2.0, 5.0, null), HealthStore.Point(start + 60, 1.001, 2.0, null, null)), source = 1)
            store.putPhoneWorkout(confirmed(start, workoutStart + 3_500))
        }
        fun check() {
            val one = store.workouts().single()
            assertEquals(workoutStart, one.start)
            assertTrue(one.fromBand && one.phoneGps)
            assertEquals(2, store.route(workoutStart).size)
            assertEquals(listOf(100), store.samples(workoutStart).map { it.hr })
            assertEquals("nothing is left of the other", 0, store.samples(workoutStart + 5).size + store.route(workoutStart + 5).size)
        }
        // Begun by the phone's clock a little later than by the band's, and in the very same second.
        for (start in listOf(workoutStart + 5, workoutStart)) {
            fun forget() {
                store.deleteWorkoutsRange(workoutStart, workoutStart)
                store.writableDatabase.delete("deleted_records", null, null)
            }
            phone(start)
            sync(workoutSummary)
            check()
            forget()
            sync(workoutSummary)
            phone(start)
            check()
            forget()
        }
    }

    @Test
    fun `one thrown away leaves nothing behind`() {
        store.putSamples(1000, samples)
        store.putRoute(1000, route, source = 1)
        store.putSamples(5000, samples)
        store.putRoute(5000, route, source = 1)
        store.dropPhoneWorkout(1000)
        assertEquals(0, store.samples(1000).size + store.route(1000).size)
        assertEquals(4, store.samples(5000).size + store.route(5000).size)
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

    /** The band's summary of the day that starts at [at], with only [slots] filled in (spec-activity-daily.md §3.2). */
    private fun daySummary(at: Long, vararg slots: Pair<Int, Long>): ActivityFile {
        val sizes = intArrayOf(4, 2, 1, 1, 1, 4, 1, 4, 1, 1, 1, 1, 3, 2, 2, 1, 1, 4, 1, 4, 1, 2, 2, 1, 1, 1, 1, 2, 1, 1)
        val filled = slots.toMap()
        val body = ByteArrayOutputStream().apply {
            repeat(4) { byte -> write((0..7).sumOf { if (byte * 8 + it in filled) 0x80 shr it else 0 }) }
            sizes.forEachIndexed { slot, size -> repeat(size) { write(((filled[slot] ?: 0) shr (8 * it)).toInt() and 0xFF) } }
        }.toByteArray()
        return ActivityFile.parse(withCrc(ActivityFileId(at, 0, 5, 0, 0, 1).toBytes() + byteArrayOf(0) + body))
    }

    /** An all-day sleep file of version 5: in bed at [inBed], two hours asleep from [start]. */
    private fun nightWithBed(start: Long, inBed: Long): ActivityFile {
        val wake = start + 7_200
        val body = ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            write(0xDF); write(0)
            write(1); le(start, 4); le(wake, 4); write(0)
            le(0, 5); le(wake - inBed, 4); le(inBed, 4); le(wake, 4)
            write(hex("FB FA FC FF 11")); le(start, 8); write(0); write(0x11); write(0); write(2)
            write(hex("10 78"))
        }.toByteArray()
        return ActivityFile.parse(withCrc(ActivityFileId(start, 0, 5, 0, 8, 0).toBytes() + byteArrayOf(0) + body))
    }

    /** What a sync does with a file. */
    private fun sync(vararg files: ActivityFile) = files.forEach { store.putRaw(it); ingest.ingest(it) }

    private fun reread() = store.rebuild(ingest::ingest)

    @Test
    fun `a rebuild that finds no room stops there and changes nothing`() {
        val days = List(3) { 1_790_000_040L + it * 86_400 }
        days.forEach { sync(BandFiles.details(mapOf(it to BandMinute(steps = 5)))) }
        // As an earlier version read them.
        store.writableDatabase.execSQL("UPDATE minutes SET steps = 4")
        val history = FullHistory(store)
        val before = rows("minutes") to rows("raw_files")
        var read = 0
        assertThrows(IllegalStateException::class.java) {
            store.rebuild {
                if (++read == 2) history.fill()
                ingest.ingest(it)
            }
        }
        history.makeRoom()
        assertEquals(before, rows("minutes") to rows("raw_files"))
        assertEquals("what comes after it is written on its own", 2, read)
        assertEquals(3, reread())
        assertEquals(listOf("5", "5", "5"), rows("minutes").map { it["steps"] })
    }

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

    private val derived = listOf(
        "minutes", "summaries", "manual", "sleep", "sleep_stages", "workouts", "workout_fields", "workout_samples", "route", "vo2max", "hrv", "breathing",
        "sleep_motion", "band_summaries", "band_alerts", "band_usage",
    )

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
        assertEquals(1, store.stages(sleeps().single { it.start == old + 40_000 }).size)
    }

    /** The file is one that this version can't read, or that was lost. */
    @Test
    fun `reading again keeps a night that no file accounts for, with its pulse, breathing and movement`() {
        val bed = nightStart - 3 * 86_400
        val up = bed + 8 * 3_600
        store.putSleep(importedSleep(bed, up).copy(source = 3), listOf(HealthStore.Stage(bed, up, SleepStage.LIGHT)), "lost")
        store.putHrv(HealthStore.Hrv(bed, up, -10_800, 48.0, 90, 90), "lost")
        store.putBreathing(HealthStore.Breathing(bed, up, -10_800, 14.5, 13.0, 16.0, 96, 90), "lost")
        store.putMotion(HealthStore.Motion(bed, up, -10_800, NightMotion(27_600, 300, 92, 3_000)), "lost")
        sync(night)
        val before = derived.associateWith(::rows)
        for (table in listOf("sleep", "sleep_stages", "hrv", "breathing", "sleep_motion")) assertTrue(table, before.getValue(table).isNotEmpty())

        assertEquals(1, reread())

        derived.forEach { assertEquals(it, before[it], rows(it)) }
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
    fun `reading again keeps when an extreme happened with the value that stays`() {
        store.putRaw(details)
        store.putSummary(DailySummary(minute, 0, maxHr = 164, maxHrTime = minute + 100, minHr = 44, minHrTime = minute + 200, maxSpo2 = 99, maxSpo2Time = minute + 300), minute + 400)
        // The only copy of the day left is a later one, from after the band started over.
        val last = DailySummary(minute, 0, maxHr = 150, maxHrTime = minute + 500, minHr = 40, minHrTime = minute + 600, maxSpo2 = 99, minSpo2 = 91, minSpo2Time = minute + 700)

        store.rebuild { store.putSummary(last, minute + 800) }

        val day = rows("summaries").single()
        assertEquals(
            listOf("164", 100L, "40", 600L, "99", 300L, "91", 700L),
            listOf("max_hr", "min_hr", "max_spo2", "min_spo2").flatMap { listOf(day[it], day["${it}_ts"]!!.toLong() - minute) },
        )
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
        store.putBreaths(nightStart + 120, nightStart + 5_000, 0, 14.5, night.id.key())
        assertTrue("nor its movement", rows("sleep_motion").isEmpty())
        assertTrue("nor its breathing", rows("breathing").isEmpty())
    }

    @Test
    fun `deleting a night removes its movement and its breathing`() {
        val other = nightStart + 86_400
        for (start in listOf(nightStart, other)) sync(nightFile(start, moves = listOf(3_600)) { 14.0 })
        store.deleteSleepRange(nightStart, nightStart)
        for (table in listOf("sleep_motion", "breathing")) assertEquals(table, listOf("$other"), rows(table).map { it["start"] })
    }

    @Test
    fun `deleting again clears a night whose raw file an older version left behind`() {
        sync(night)
        store.writableDatabase.execSQL("DELETE FROM sleep")
        assertEquals(1, store.deleteSleepRange(0, nightStart + 86_400))
        assertTrue(rows("raw_files").isEmpty())
    }

    @Test
    fun `before a deletion as many are counted as it deletes`() {
        val nap = nightStart + 12 * 3600
        val end = nightStart + 86_400
        sync(allDay(nightStart, nap), workoutSummary)
        assertEquals(1, store.countSleepRange(nightStart, nightStart + 60))
        assertEquals(2, store.countSleepRange(0, end))
        // One that only its raw file still knows.
        store.writableDatabase.execSQL("DELETE FROM sleep WHERE start = $nap")
        assertEquals(2, store.countSleepRange(0, end))
        assertEquals("counting takes nothing away", listOf(nightStart), sleeps().map { it.start })
        assertEquals(2, store.deleteSleepRange(0, end))
        assertEquals(0, store.countSleepRange(0, end))

        assertEquals(0, store.countWorkoutsRange(0, workoutStart - 1))
        assertEquals(1, store.countWorkoutsRange(0, workoutStart))
        assertEquals(1, store.deleteWorkoutsRange(0, workoutStart))
        assertEquals(0, store.countWorkoutsRange(0, workoutStart))
    }

    @Test
    fun `an import doesn't bring a deleted night back`() {
        sync(night)
        store.deleteSleepRange(nightStart, nightStart)
        var added = true
        store.importBatch { added = it.sleep(importedSleep(nightStart), emptyList()) }
        assertFalse(added)
        reread()
        assertEquals(emptyList<HealthStore.Sleep>(), sleeps())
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
        assertTrue(rows("workout_fields").isEmpty())
        assertEquals("points still waiting for a workout stay", 1, store.route(0).size)
    }

    @Test
    fun `what was heard after a workout has no file of its own, outlives a rebuild and goes with the workout`() {
        val other = importedWorkout(workoutStart - 86_400)
        store.importBatch { it.workout(other) }
        sync(workoutSummary)
        fun heard(end: Long) = List(150) { HealthStore.Sample(end + 1 + it, 140 - it / 5, null, null) }
        val end = store.workout(workoutStart)!!.end
        store.putSamples(0, heard(other.end) + heard(end))
        reread()
        assertEquals(heard(other.end) + heard(end), store.samples(0))

        store.deleteWorkoutsRange(workoutStart, workoutStart)
        assertEquals("the other one keeps its own", heard(other.end), store.samples(0))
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
        // Without what schema 7 and those from 9 on added the file is what version 6 wrote.
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.before13()
            listOf("deleted_records", "external_records", "external_reads", "health_sent", "workout_fields", "sleep_motion").forEach { t -> it.execSQL("DROP TABLE $t") }
            it.without("minutes", EXTRA_COLUMNS.toSet())
            it.without("summaries", ADDED_IN_11.getValue("summaries"))
            it.without("sleep", ADDED_IN_11.getValue("sleep"))
            it.version = 6
        }

        store = HealthStore(RuntimeEnvironment.getApplication())
        ingest = HealthIngest(store)

        store.fillDropped()
        store.fillSummaryFields()

        tables.forEach { assertEquals(it, before[it], rows(it)) }
        assertEquals(HealthStore.SCHEMA_VERSION, store.readableDatabase.version)
        assertFalse(store.isWorkoutDeleted(workoutStart))
        assertEquals(1, store.deleteWorkoutsRange(workoutStart, workoutStart))
        assertTrue(store.isWorkoutDeleted(workoutStart))
    }

    /** The columns schema 11 added, by table. */
    private val ADDED_IN_11 = mapOf(
        "summaries" to setOf("max_hr_ts", "min_hr_ts", "max_spo2_ts", "min_spo2_ts"),
        "sleep" to setOf("in_bed"),
    )

    /** Every column of every table as SQLite sees it; the order may differ between an upgraded and a new database. */
    private fun schema(): Map<String, Set<String>> = store.readableDatabase.rawQuery(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata'", null,
    ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }.associateWith { table ->
        store.readableDatabase.rawQuery("PRAGMA table_info($table)", null).use { c ->
            buildSet { while (c.moveToNext()) add((1 until c.columnCount).joinToString { c.getString(it) ?: "null" }) }
        }
    }

    /** A night in the kind of file that no Band 10 is known to send, with its beats too: the app keeps the file and tells nothing of it. */
    private fun untoldNight(start: Long) = BandFiles.sleep(listOf(BandSleep(start, listOf(1 to 240))), subtype = 7) { 14.0 }

    @Test
    fun `a database as version 1 wrote it ends like a new one, whole, and can be read again`() {
        sync(night, workoutSummary, details, nightFile(nightStart - 86_400) { 14.0 }, untoldNight(nightStart - 2 * 86_400))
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
            ) + ADDED_IN_11.getValue("summaries"),
            "sleep" to ADDED_IN_11.getValue("sleep"),
            "workouts" to setOf(
                "vo2_max", "vo2_max_level", "recovery_hours", "anaerobic_effect", "aerobic_level", "anaerobic_level", "load_level", "vitality_gain",
            ),
        )
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.before13()
            listOf(
                "vo2max", "hrv", "breathing", "deleted_records", "health_export_pending", "external_records", "external_reads", "health_sent", "workout_fields",
                "sleep_motion",
            ).forEach { db.execSQL("DROP TABLE $it") }
            later.forEach { (table, added) -> db.without(table, added) }
            db.version = 1
        }

        store = HealthStore(RuntimeEnvironment.getApplication())
        ingest = HealthIngest(store)

        val upgraded = schema()
        assertEquals(fresh.keys, upgraded.keys)
        fresh.forEach { (table, columns) -> assertEquals(table, columns, upgraded[table]) }
        (derived - listOf("hrv", "breathing", "workout_fields", "sleep_motion")).forEach { table ->
            fun old(rows: List<Map<String, String?>>) = rows.map { it - later[table].orEmpty() }
            assertEquals(table, old(before.getValue(table)), old(rows(table)))
        }
        val variability = before.getValue("hrv")
        assertEquals(1, variability.size)
        assertEquals("nobody is told of a night before it is measured", emptyList<HealthStore.Hrv>(), store.hrv(Long.MIN_VALUE, Long.MAX_VALUE))
        assertEquals(1, store.fillHrv())
        assertEquals(variability, rows("hrv"))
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
    fun `an update to schema 11 loses nothing and finds what was dropped in the band's files`() {
        val midnight = 1_795_132_800L
        fun bandDay(at: Long) = daySummary(at, 0 to 9_000L, 4 to 164L, 5 to at + 100, 6 to 44L, 7 to at + 200, 16 to 99L, 17 to at + 300, 18 to 92L, 19 to at + 400)
        store.importBatch { w ->
            w.day(midnight - 5 * 86_400, 0, day(100))
            w.workout(importedWorkout(midnight - 5 * 86_400))
            w.sleep(importedSleep(midnight - 5 * 86_400), emptyList())
        }
        sync(bandDay(midnight), bandDay(midnight + 86_400), nightWithBed(nightStart, nightStart - 600), workoutSummary)
        // The second day's maximum came from an earlier copy, which the band has replaced since.
        store.writableDatabase.execSQL("UPDATE summaries SET max_hr = 171, max_hr_ts = NULL WHERE ts = ${midnight + 86_400}")
        val whole = derived.associateWith(::rows)
        assertEquals(listOf("$nightStart" to "${nightStart - 600}"), whole.getValue("sleep").filter { it["in_bed"] != null }.map { it["start"] to it["in_bed"] })
        val path = store.writableDatabase.path
        store.close()
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.before13()
            db.execSQL("DROP TABLE workout_fields")
            db.execSQL("DROP TABLE sleep_motion")
            ADDED_IN_11.forEach { (table, columns) -> db.without(table, columns) }
            db.version = 10
        }

        store = HealthStore(RuntimeEnvironment.getApplication())
        ingest = HealthIngest(store)

        val emptied = whole.mapValues { (table, rows) -> rows.map { row -> row.mapValues { (column, v) -> v.takeIf { column !in ADDED_IN_11[table].orEmpty() } } } }
        (derived - "workout_fields").forEach { assertEquals(it, emptied[it], rows(it)) }
        assertTrue(rows("workout_fields").isEmpty())

        assertEquals(FilledFields(days = 2, nights = 1, workouts = 1), store.fillSummaryFields())
        derived.forEach { assertEquals(it, whole[it], rows(it)) }
        assertEquals("again finds nothing left to fill", FilledFields(0, 0, 0), store.fillSummaryFields())
        derived.forEach { assertEquals(it, whole[it], rows(it)) }
    }

    /** Closes the store and opens it again as an update from schema 11 finds it. */
    private fun updateFrom11() {
        val path = store.writableDatabase.path
        store.close()
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.before13()
            db.execSQL("DROP TABLE sleep_motion")
            db.version = 11
        }
        store = HealthStore(RuntimeEnvironment.getApplication())
        ingest = HealthIngest(store)
    }

    /** What the files of past nights bring back when they are read again after an update. */
    private val measured = listOf("sleep_motion", "breathing")

    @Test
    fun `an update from before schema 12 changes nothing else and measures the past nights from their files`() {
        val file = nightFile(nightStart, moves = listOf(3_600, 3_610, 9_000)) { 14.0 }
        store.importBatch { it.sleep(importedSleep(nightStart - 3 * 86_400), emptyList()) }
        sync(file, workoutSummary, details)
        store.acknowledgeHealthExport(store.pendingHealthExport().sequence)
        val tables = derived + "raw_files"
        val whole = tables.associateWith(::rows)
        measured.forEach { assertEquals(it, 1, whole.getValue(it).size) }

        updateFrom11()

        (tables - measured - "hrv").forEach { assertEquals(it, whole[it], rows(it)) }
        measured.forEach { assertTrue(it, rows(it).isEmpty()) }

        assertEquals(listOf(1, 1, 1), listOf(store.fillMotion(), store.fillBreathing(), store.fillHrv()))
        tables.forEach { assertEquals(it, whole[it], rows(it)) }
        assertEquals("sent to Health Connect again", listOf(file.id.key()), rows("health_export_pending").map { it["file_key"] })
        store.acknowledgeHealthExport(store.pendingHealthExport().sequence)

        assertEquals("again finds nothing left to measure", listOf(0, 0, 0), listOf(store.fillMotion(), store.fillBreathing(), store.fillHrv()))
        tables.forEach { assertEquals(it, whole[it], rows(it)) }
        assertEquals(0, store.pendingHealthExportCount())
    }

    @Test
    fun `measuring past nights again keeps to those that are still there`() {
        val deleted = nightFile(nightStart - 86_400, moves = listOf(3_600)) { 14.0 }
        sync(deleted, nightFile(nightStart, moves = listOf(3_600)) { 14.0 })
        store.deleteSleepRange(nightStart - 86_400, nightStart - 86_400)
        // A copy of the file that a backup brought back.
        store.putRaw(deleted)
        updateFrom11()
        assertEquals(listOf(1, 1), listOf(store.fillMotion(), store.fillBreathing()))
        measured.forEach { table -> assertEquals(table, listOf("$nightStart"), rows(table).map { it["start"] }) }
    }

    @Test
    fun `of two files of one night the later counts, however often the past is measured`() {
        sync(nightFile(nightStart, moves = listOf(3_600)) { 13.0 }, nightFile(nightStart + 300, moves = listOf(5_400)) { 16.0 })
        val synced = measured.associateWith(::rows)
        synced.forEach { (table, rows) -> assertEquals(table, listOf("${nightStart + 300}"), rows.map { it["start"] }) }
        updateFrom11()
        for (found in listOf(1, 0)) {
            assertEquals(listOf(found, found), listOf(store.fillMotion(), store.fillBreathing()))
            assertEquals(synced, measured.associateWith(::rows))
        }
    }

    @Test
    fun `every turn of a restless night is counted`() {
        sync(nightFile(nightStart, moves = (40..14_360 step 40).toList()))
        val night = store.motion(0, Long.MAX_VALUE).single().night
        assertEquals(359, night.moves)
        assertEquals(40, night.longestStill)
    }

    @Test
    fun `reading again keeps the movement and the breathing of a night whose file is gone`() {
        val file = nightFile(nightStart - 86_400, moves = listOf(3_600, 7_200)) { 14.0 }
        sync(file, nightFile(nightStart, moves = listOf(5_400)) { 16.0 })
        store.writableDatabase.delete("raw_files", "key = ?", arrayOf(file.id.key()))
        val before = derived.associateWith(::rows)
        assertEquals(1, reread())
        derived.forEach { assertEquals(it, before[it], rows(it)) }
        measured.forEach { assertEquals(it, 2, rows(it).size) }
    }

    @Test
    fun `a nap has no movement and no breathing of its own, nor a night that turned out to be one`() {
        val zone = java.time.ZoneId.systemDefault()
        val afternoon = java.time.LocalDate.of(2026, 11, 21).atTime(14, 0).atZone(zone).toEpochSecond()
        val nap = nightFile(afternoon, minutes = 120, moves = listOf(3_600)) { 14.0 }
        sync(nap)
        assertTrue(sleeps().single().nap)
        measured.forEach { assertTrue(it, rows(it).isEmpty()) }
        store.putBreaths(afternoon, afternoon + 11_000, 0, 14.5, nap.id.key())
        measured.forEach { assertEquals(it, 1, rows(it).size) }
        sync(nap)
        measured.forEach { assertTrue(it, rows(it).isEmpty()) }
    }

    @Test
    fun `filling in leaves alone a night and a workout that came from elsewhere`() {
        store.putRaw(workoutSummary)
        store.putRaw(nightWithBed(nightStart, nightStart - 600))
        store.importBatch { w ->
            w.workout(importedWorkout(workoutStart))
            w.sleep(importedSleep(nightStart, nightStart + 7_200), emptyList())
        }
        val before = derived.associateWith(::rows)
        assertEquals(FilledFields(0, 0, 0), store.fillSummaryFields())
        derived.forEach { assertEquals(it, before[it], rows(it)) }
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
        store.putBreaths(1000, 9000, 0, 15.0, "a")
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
