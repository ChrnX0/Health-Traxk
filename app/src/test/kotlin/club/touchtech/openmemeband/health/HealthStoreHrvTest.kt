package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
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
 * How much the heart varied from one beat to the next over each night, in the database. Until schema 19 the numbers had the band's own error in
 * them, so they are worked out again from its files, and nobody is told one by the old account beside one by the new. JUnit 4, for Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthStoreHrvTest {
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

    private fun nights() = store.hrv(0, Long.MAX_VALUE)

    /**
     * A night whose heart varies by 26 ms from one beat to the next. With each placed some 10 ms early or late, and then on a step of 40, the numbers
     * of the band vary by 46. What is left of that after the account was 27 to 30 on twenty such nights.
     */
    private fun night(start: Long, minutes: Int = 240) = nightFile(start, minutes) { 14.0 }

    /** The same, of which the band found the beats only in the first [minutes]. */
    private fun cut(start: Long, minutes: Int) = nightFile(start) { at -> if (at < start + minutes * 60) 14.0 else null }

    /** A night whose heart varies by 4 ms, less than such a band can tell. */
    private fun steady(start: Long) = nightFile(start) { 0.0 }

    private fun assertTooSteady(start: Long) {
        assertNull(store.hrvFor(start, start + 14_400))
        assertTrue(store.hrvTooSteady(start, start + 14_400))
        assertEquals("its beats are kept all the same", start, store.hrvRawFile(start, start + 14_400)?.id?.timestamp)
    }

    /** Closes the store and opens it again as an update from the version before finds it. */
    private fun updateFrom18() {
        val path = store.writableDatabase.path
        store.close()
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.before19()
            it.version = 18
        }
        store = HealthStore(RuntimeEnvironment.getApplication())
        ingest = HealthIngest(store)
    }

    @Test
    fun `a night's variability is the heart's own, without the error of the band`() {
        sync(night(evening))
        val night = nights().single()
        assertEquals(listOf(evening, evening + 14_400), listOf(night.start, night.end))
        assertEquals(26.0, night.rmssd!!, 4.0)
        assertFalse(store.hrvTooSteady(evening, evening + 14_400))
        assertEquals("every five minutes of it", 48, night.windows)
        assertTrue("$night", night.used in 40..48)
    }

    @Test
    fun `a heart that varies less than the band can tell has no number, and that is known`() {
        sync(steady(evening))
        assertEquals(emptyList<HealthStore.Hrv>(), nights())
        assertTooSteady(evening)
        assertNull("nothing was measured", store.lastMeasured()[HealthStore.Measured.HRV])
        assertFalse("another night says nothing of its own", store.hrvTooSteady(evening + day, evening + day + 14_400))
    }

    @Test
    fun `what a file told before gives way to what it tells now, be it no number`() {
        // The band hands a night over as its wearer gets up, and whole an hour later.
        sync(night(evening, minutes = 200))
        assertEquals(1, nights().size)
        sync(steady(evening))
        assertEquals(emptyList<HealthStore.Hrv>(), nights())
        assertTooSteady(evening)
    }

    @Test
    fun `a file that comes again with fewer beats tells no more than those`() {
        sync(night(evening))
        sync(cut(evening, minutes = 120))
        assertTrue("${nights()}", nights().single().used in 20..24)
        sync(cut(evening, minutes = 40))
        assertEquals(emptyList<HealthStore.Hrv>(), nights())
        assertFalse(store.hrvTooSteady(evening, evening + 14_400))
    }

    @Test
    fun `a sleep is told by the night it shares the most of`() {
        store.putHrv(HealthStore.Hrv(evening, evening + 14_400, -10_800, 31.0, 48, 40), "one")
        store.putHrv(HealthStore.Hrv(evening + 15_000, evening + 29_400, -10_800, null, 48, 40), "two")
        assertEquals(31.0, store.hrvFor(evening, evening + 15_600)!!, 0.0)
        assertFalse(store.hrvTooSteady(evening, evening + 15_600))
        assertNull(store.hrvFor(evening + 13_800, evening + 29_400))
        assertTrue(store.hrvTooSteady(evening + 13_800, evening + 29_400))
    }

    @Test
    fun `the number of a piece of a night isn't told for a whole one without`() {
        sync(steady(evening), night(evening + 1_200, minutes = 200))
        assertEquals(emptyList<HealthStore.Hrv>(), nights())
        assertTooSteady(evening)
    }

    // --- an app installed before ---

    @Test
    fun `nights of an earlier account are told to nobody until they are worked out again`() {
        val files = Array(3) { night(evening + it * day) }
        sync(*files)
        val right = nights()
        updateFrom18()
        assertEquals(HealthStore.SCHEMA_VERSION, store.readableDatabase.version)
        assertEquals(emptyList<HealthStore.Hrv>(), nights())
        assertNull(store.hrvFor(evening, evening + 14_400))
        assertNull(store.lastMeasured()[HealthStore.Measured.HRV])
        assertEquals("the beats of a night are found all the same", files[0].id, store.hrvRawFile(evening, evening + 14_400)?.id)

        val told = store.changes.value
        assertEquals(3, store.fillHrv())
        assertEquals(right, nights())
        assertEquals("the screens hear of it", told + 1, store.changes.value)

        assertEquals("once is enough", 0, store.fillHrv())
        assertEquals(told + 1, store.changes.value)
    }

    @Test
    fun `what came out of a damaged history of an earlier version is worked out again too`() {
        sync(night(evening))
        val right = nights()
        store.writableDatabase.execSQL("UPDATE hrv SET rmssd = 36, account = NULL")
        assertEquals(emptyList<HealthStore.Hrv>(), nights())
        assertEquals(1, store.fillHrv())
        assertEquals(right, nights())
    }

    @Test
    fun `a night whose file is gone, or whose heart hardly varied, has no number any more`() {
        val gone = night(evening - day)
        val steady = steady(evening + day)
        sync(gone, night(evening), steady)
        val right = nights()
        assertEquals(listOf(evening - day, evening), right.map { it.start })
        updateFrom18()
        store.writableDatabase.delete("raw_files", "key = ?", arrayOf(gone.id.key()))
        assertTrue(store.hrvWaits())
        assertFalse("what the account of before told says nothing of this", store.hrvTooSteady(evening + day, evening + day + 14_400))
        assertEquals(2, store.fillHrv())
        assertEquals(right.takeLast(1), nights())
        assertTooSteady(evening + day)
        assertFalse("nothing is known of a night without a file", store.hrvTooSteady(evening - day, evening - day + 14_400))
        assertFalse("something is left to work out", store.hrvWaits())
    }

    @Test
    fun `the weeks that say what is usual come first, and all at once`() {
        sync(*Array(100) { night(evening - it * day) })
        val right = nights()
        updateFrom18()
        val seen = mutableListOf<List<HealthStore.Hrv>>()
        val screen = CoroutineScope(Dispatchers.Unconfined)
        screen.launch { store.changes.drop(1).collect { seen += nights() } }
        assertEquals(100, store.fillHrv())
        screen.cancel()
        assertEquals("what is usual is never told from a part of its nights", listOf(right.takeLast(91), right), seen)
    }

    @Test
    fun `a night erased while it is worked out again stays away`() {
        sync(night(evening), night(evening + day))
        val right = nights()
        updateFrom18()
        store.fillHrv { file -> SleepIngest.hrv(file).also { if (file.id.timestamp == evening) store.deleteSleepRange(evening, evening) } }
        assertEquals(right.takeLast(1), nights())
    }

    @Test
    fun `a file that comes again while it is worked out tells by itself, be it no number`() {
        for (again in listOf(steady(evening), cut(evening, minutes = 40))) {
            sync(night(evening, minutes = 200))
            updateFrom18()
            store.fillHrv { file -> SleepIngest.hrv(file).also { sync(again) } }
            assertEquals(emptyList<HealthStore.Hrv>(), nights())
        }
    }

    @Test
    fun `a piece of a night that comes meanwhile doesn't take the place of the whole`() {
        sync(night(evening))
        val right = nights()
        updateFrom18()
        sync(night(evening + 1_200, minutes = 200))
        store.fillHrv()
        assertEquals(right, nights())
    }

    // --- what is said of it ---

    private val untold get() = NewHrvScale.isUntold(RuntimeEnvironment.getApplication())

    @Test
    fun `whoever knew the numbers of before is to be told, even with the app closed halfway`() {
        sync(night(evening), night(evening + day))
        updateFrom18()
        assertFalse(untold)
        val meanwhile = mutableListOf<Boolean>()
        store.fillHrv { file -> SleepIngest.hrv(file).also { meanwhile += untold } }
        assertEquals("known before any number changes", listOf(true, true), meanwhile)
        assertTrue(untold)

        NewHrvScale.told(RuntimeEnvironment.getApplication())
        store.fillHrv()
        assertFalse("nothing has changed since", untold)
    }

    @Test
    fun `whoever saw no number of before has nothing to be told`() {
        sync(night(evening))
        store.fillHrv()
        // What an update finds of the nights of an app that knew nothing of HRV.
        store.writableDatabase.execSQL("UPDATE hrv SET start = -1, end_ts = -1, tz = NULL, rmssd = NULL, windows = NULL, used = NULL, account = NULL")
        assertEquals(1, store.fillHrv())
        assertFalse(untold)
    }
}

/** Puts the variability of each night back as versions before schema 19 kept it: a number by itself, with the band's own error in it. */
internal fun SQLiteDatabase.before19() {
    before20()
    execSQL("ALTER TABLE hrv RENAME TO newer")
    execSQL("CREATE TABLE hrv (start INTEGER PRIMARY KEY, end_ts INTEGER, tz INTEGER, rmssd REAL, windows INTEGER, used INTEGER, file TEXT)")
    execSQL("INSERT INTO hrv SELECT start, end_ts, tz, COALESCE(rmssd, 18) + 10, windows, used, file FROM newer")
    execSQL("DROP TABLE newer")
}
