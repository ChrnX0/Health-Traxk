package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.activity.ActivityFile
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

/**
 * How fast the person breathed over each night, in the database. It is worked out from the beats in the band's files; until schema 18 the app
 * kept another number of the band's in its place. What it shares with the movement of a night is in [HealthStoreTest]. JUnit 4, for Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthStoreBreathingTest {
    private lateinit var store: HealthStore
    private lateinit var ingest: HealthIngest

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
        ingest = HealthIngest(store)
    }

    @After
    fun close() = store.close()

    private val evening = 1_795_212_600L
    private val day = 86_400L

    private fun sync(vararg files: ActivityFile) = files.forEach { store.putRaw(it); ingest.ingest(it) }

    private fun nights() = store.breathing(0, Long.MAX_VALUE)

    /** Four hours of sleep from [evening], breathing 13 times a minute in the first half and 16 in the second. */
    private val quickening = nightFile(evening, moves = listOf(3_600)) { if (it < evening + 7_200) 13.0 else 16.0 }

    @Test
    fun `a night's breathing is worked out from the beats in its file`() {
        sync(quickening)
        val night = nights().single()
        assertEquals(listOf(evening, evening + 14_400), listOf(night.start, night.end))
        assertEquals(13.0, night.low, 0.3)
        assertEquals(16.0, night.high, 0.3)
        assertTrue("$night", night.rate in night.low..night.high)
        assertEquals("every five minutes of it", 48, night.windows)
        assertTrue("$night", night.used in 40..48)
    }

    @Test
    fun `a night whose beats don't tell the breathing has none, and keeps all the rest`() {
        sync(nightFile(evening, moves = listOf(3_600)) { 6.0 }, nightFile(evening + day, moves = listOf(3_600)))
        assertTrue("${nights()}", nights().isEmpty())
        assertEquals(2, store.motion(0, Long.MAX_VALUE).size)
        assertEquals("a band that keeps no beats has no variability either", listOf(evening), store.hrv(0, Long.MAX_VALUE).map { it.start })
    }

    @Test
    fun `every figure of a night's breathing lands in its own column`() {
        val night = HealthStore.Breathing(evening, evening + 20_000, -10_800, 14.6, 12.9, 16.4, windows = 66, used = 51)
        val next = HealthStore.Breathing(evening + day, evening + day + 19_000, -14_400, 15.2, 13.3, 17.1, windows = 63, used = 44)
        assertTrue(store.putBreathing(next, "b"))
        assertTrue(store.putBreathing(night, "a"))
        assertEquals(listOf(night, next), nights())
        assertEquals("one that touches the time asked for", listOf(night), store.breathing(evening + 19_999, evening + day))
    }

    @Test
    fun `a night's breathing is of the same record as its sleep, the later one unless that is only a piece`() {
        val whole = HealthStore.Breathing(evening, evening + 20_000, 0, 14.6, 12.9, 16.4, windows = 66, used = 51)
        assertTrue(store.putBreathing(whole, "a"))
        assertFalse("a piece of it, though clearer", store.putBreathing(whole.copy(start = evening + 11_000, windows = 30, used = 30), "a"))
        assertEquals(listOf(whole), nights())
        val later = whole.copy(start = evening + 300, end = evening + 20_100, rate = 14.4, used = 40)
        assertTrue("later, though less of it is clear", store.putBreathing(later, "b"))
        assertEquals(listOf(later), nights())
        assertFalse("an older file read again", store.putBreathing(whole, "a", newer = false))
        assertFalse("itself read again", store.putBreathing(later, "b", newer = false))
        assertEquals(listOf(later), nights())
    }

    @Test
    fun `sleeps that share a few minutes keep their own breathing, and the closest one's is found`() {
        store.putBreaths(evening, evening + 20_100, 0, 14.9, "a")
        store.putBreaths(evening + 19_800, evening + 40_000, 0, 15.2, "b")
        assertEquals(15.2, store.breathingFor(evening + 19_000, evening + 25_000)!!.rate, 0.0)
        assertEquals(14.9, store.breathingFor(evening + 10_000, evening + 20_200)!!.rate, 0.0)
        assertNull(store.breathingFor(evening + 40_000, evening + 50_000))
    }

    @Test
    fun `the stretches of a night come from its file, and there are none once it is gone`() {
        sync(quickening)
        val night = nights().single()
        val stretches = store.breathingStretches(night)
        assertEquals(night.used, stretches.size)
        val change = evening + 7_200
        for (stretch in stretches) {
            assertTrue("$stretch", stretch.start >= evening && stretch.end <= evening + 14_400)
            // Where one pace gives way to the other, a window may show either.
            if (stretch.end < change) assertEquals("$stretch", 13.0, stretch.rate, 0.5)
            if (stretch.start > change) assertEquals("$stretch", 16.0, stretch.rate, 0.5)
        }
        store.writableDatabase.delete("raw_files", null, null)
        assertTrue(store.breathingStretches(night).isEmpty())
    }

    // --- an app installed before ---

    /** Closes the store and opens it again as an update from the version before finds it. */
    private fun updateFrom17() {
        val path = store.writableDatabase.path
        store.close()
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.before18()
            it.version = 17
        }
        store = HealthStore(RuntimeEnvironment.getApplication())
        ingest = HealthIngest(store)
    }

    @Test
    fun `an app from before keeps the movement of each night and loses the number that wasn't its breathing`() {
        val gone = nightFile(evening - day, moves = listOf(3_600, 7_200)) { 14.0 }
        sync(gone, quickening)
        store.writableDatabase.delete("raw_files", "key = ?", arrayOf(gone.id.key()))
        store.acknowledgeHealthExport(store.pendingHealthExport().sequence)
        val moved = store.motion(0, Long.MAX_VALUE)
        val right = nights()
        assertEquals(2 to 2, moved.size to right.size)

        updateFrom17()

        assertEquals(HealthStore.SCHEMA_VERSION, store.readableDatabase.version)
        assertEquals(moved, store.motion(0, Long.MAX_VALUE))
        assertTrue("${nights()}", nights().isEmpty())
        assertEquals("only one of them has its file still", 1, store.fillBreathing())
        assertEquals(right.takeLast(1), nights())
        assertEquals("the right number goes to Health Connect", listOf(evening), store.pendingHealthExport().fileTimes)
        store.acknowledgeHealthExport(store.pendingHealthExport().sequence)
        assertEquals("again finds nothing left to work out", 0, store.fillBreathing())
        assertEquals(0, store.pendingHealthExportCount())
        assertEquals(moved, store.motion(0, Long.MAX_VALUE))
    }
}

/**
 * Puts the movement and the breathing of each night back as versions before schema 18 kept them, with the number that they took for the
 * breathing: how unsteady the band found the arm while it lay still.
 */
internal fun SQLiteDatabase.before18() {
    before19()
    fun back(table: String, columns: String, values: String) {
        execSQL("ALTER TABLE $table RENAME TO newer")
        execSQL("CREATE TABLE $table (start INTEGER PRIMARY KEY, end_ts INTEGER, tz INTEGER, $columns, file TEXT)")
        execSQL("INSERT INTO $table SELECT start, end_ts, tz, $values, file FROM newer")
        execSQL("DROP TABLE newer")
    }
    back("breathing", "average REAL, low INTEGER, high INTEGER, samples INTEGER", "15.3, 9, 27, 60")
    back(
        "sleep_motion",
        "seconds INTEGER, moving INTEGER, moves INTEGER, longest_still INTEGER, breaths REAL, breaths_low INTEGER, breaths_high INTEGER, breaths_seconds INTEGER",
        "seconds, moving, moves, longest_still, 15.3, 9, 27, seconds",
    )
}
