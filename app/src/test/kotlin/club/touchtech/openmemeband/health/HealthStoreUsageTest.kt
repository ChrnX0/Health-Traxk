package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.activity.BandAlert
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.protocol.features.UsageRecord.Line
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What a band noted about its own use, kept because the band throws it away once the phone has it. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthStoreUsageTest {
    private lateinit var store: HealthStore
    private val t = 1_797_786_000L

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private fun lit(at: Long, seconds: Long, code: Int = 5) = Line(1, "$code", t + at, seconds, "")

    @Test
    fun `a line is kept as the band wrote it, and once however often it comes`() {
        val charge = Line(3, "3", t, 2_880, "20,2,100,4,170,0")
        val app = Line(2, "com.example.timer", t + 60, 30, "1")
        assertEquals(3, store.putUsage(listOf(app, charge, lit(0, 4)), band = 1))
        // The link fell before the band knew that the phone had the file: it comes again, with more in it.
        assertEquals(1, store.putUsage(listOf(app, charge, lit(0, 4), lit(90, 3)), band = 1))
        assertEquals(listOf(lit(0, 4), charge, app, lit(90, 3)), store.usage(1, t, t + 10_000))
        assertEquals(4, store.counts()["band_usage"])
    }

    @Test
    fun `what two bands did at the same moment is kept apart`() {
        store.putUsage(listOf(lit(0, 4)), band = 1)
        store.putUsage(listOf(lit(0, 4), lit(5, 9)), band = 2)
        assertEquals(listOf(lit(0, 4)), store.usage(1, t, t + 100))
        assertEquals(listOf(lit(0, 4), lit(5, 9)), store.usage(2, t, t + 100))
        assertEquals(emptyList<Line>(), store.usage(3, t, t + 100))
    }

    @Test
    fun `a period has what began before it and was still going on`() {
        val charge = Line(3, "3", t - 7_200, 7_201, "20,2,100,4,170,0")
        store.putUsage(listOf(charge, lit(-10, 10), lit(-9, 10), lit(0, 0), lit(99, 40), lit(100, 5)), band = 1)
        assertEquals(listOf(charge, lit(-9, 10), lit(0, 0), lit(99, 40)), store.usage(1, t, t + 100))
    }

    /** They are a few in thousands of lines, and months of them are asked for at once. */
    @Test
    fun `when it was put on, taken off, charged and turned off is found without going through the rest`() {
        val on = lit(2, 0, code = 17)
        val off = lit(3, 0, code = 18)
        val charge = Line(3, "3", t + 5, 2_880, "20,2,100,4,170,0")
        val dark = Line(3, "15", t + 9_000, 0, "1,1,0,0,0,0")
        val others = listOf(lit(0, 4), lit(6, 3, code = 3), lit(7, 3, code = 15), Line(3, "17", t + 8, 0, "70,0,0,0,0,0"))
        store.putUsage(others + dark + charge + off + on, band = 1)
        store.putUsage(listOf(charge.copy(at = t + 1)), band = 2)
        assertEquals(listOf(on, off, charge, dark), store.usageChanges(1, t, t + 9_001))
        assertEquals(listOf(off, charge), store.usageChanges(1, t + 3, t + 9_000))
        val steps = store.asked { store.usageChanges(1, t, t + 9_001) }.flatMap(store::plan)
        assertEquals("$steps", listOf(true), steps.map { "band_usage_changes (band=? AND at>? AND at<?)" in it })
    }

    @Test
    fun `reading the files of the band again takes nothing from it`() {
        val lines = listOf(lit(0, 4), Line(3, "15", t + 9, 0, "1,1,0,0,0,0"))
        store.putUsage(lines, band = 1)
        store.rebuild { }
        assertEquals(lines, store.usage(1, t, t + 100))
    }

    @Test
    fun `an update from the version before only adds to what there is`() {
        store.putAlerts(listOf(BandAlert(BandAlertKind.IRREGULAR_RHYTHM, t, t + 60, null, emptyList())), tz = 0, band = 1)
        val path = store.writableDatabase.path
        store.close()
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.before15()
            it.version = 14
        }
        store = HealthStore(RuntimeEnvironment.getApplication())
        assertEquals(1, store.alerts(t, t + 1).size)
        assertEquals(1, store.putUsage(listOf(lit(0, 4)), band = 1))
        assertEquals(listOf(lit(0, 4)), store.usage(1, t, t + 100))
    }
}

/** Takes away what schema 15 added, as in a database that an earlier version wrote. */
internal fun SQLiteDatabase.before15() = execSQL("DROP TABLE band_usage")
