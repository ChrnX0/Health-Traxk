package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.protocol.activity.BandAlert
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.protocol.activity.BandUse
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.MissingReadings.Stretch
import club.touchtech.openmemeband.protocol.activity.MissingReadings.Why
import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.protocol.features.UsageRecord.Line
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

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
        assertEquals("the app calls a change what the database does", listOf(dark, charge, off, on), (others + dark + charge + off + on).filter(BandUse::isChange))
        assertEquals(listOf(off, charge), store.usageChanges(1, t + 3, t + 9_000))
        val steps = store.asked { store.usageChanges(1, t, t + 9_001) }.flatMap(store::plan)
        assertEquals("$steps", listOf(true), steps.map { "band_usage_changes (band=? AND at>? AND at<?)" in it })
    }

    private fun slept(band: Int, at: Long, hours: Int) = store.putNight(band, BandSleep(at, listOf(1 to hours * 60)))

    /** One on the wrist and one in a drawer: each noted its own. */
    @Test
    fun `a night is told by the band that recorded it`() {
        fun off(sleep: Long) = store.offWrist(sleep, sleep, sleep + 8 * HOUR, asleep = emptyList()).map { it.start - t to it.end - t }
        slept(band = 1, at = t, hours = 3)
        slept(band = 2, at = t + 5 * DAY, hours = 3)
        store.putUsage(listOf(lit(3 * HOUR, 0, TAKEN_OFF), lit(4 * HOUR, 0, PUT_ON), lit(4 * DAY, 0, TAKEN_OFF)), band = 1)
        store.putUsage(listOf(lit(-DAY, 0, TAKEN_OFF), lit(5 * DAY - HOUR, 0, PUT_ON), lit(5 * DAY + 7 * HOUR, 0, TAKEN_OFF)), band = 2)
        assertEquals(listOf(3 * HOUR to 4 * HOUR), off(t))
        assertEquals(listOf(5 * DAY + 7 * HOUR to 5 * DAY + 8 * HOUR), off(t + 5 * DAY))
        // What the person brought from another app has no band, and what isn't there has nothing.
        store.putSleep(HealthStore.Sleep(t + 9 * DAY, t + 9 * DAY + 3 * HOUR, 0, 61, 302, 93, 14, 77, 55, 96, false, 8), emptyList(), HealthStore.IMPORT_FILE)
        assertEquals(emptyList<Pair<Long, Long>>(), off(t + 9 * DAY))
        assertEquals(emptyList<Pair<Long, Long>>(), off(t + 20 * DAY))
    }

    /** It goes back to the last time that it was put on or taken off, weeks before if it has to. */
    @Test
    fun `a night knows how it began, and doubts what its own sleep denies`() {
        slept(band = 1, at = t, hours = 7)
        store.putUsage(listOf(lit(-20 * DAY, 0, TAKEN_OFF), lit(HOUR, 0, PUT_ON), lit(9 * HOUR, 0, TAKEN_OFF)), band = 1)
        fun off(vararg asleep: WearLog.Span) = store.offWrist(t, t, t + 8 * HOUR, asleep.toList())
        assertEquals(listOf(WearLog.Span(t, t + HOUR)), off(WearLog.Span(t + HOUR, t + 8 * HOUR)))
        assertEquals(emptyList<WearLog.Span>(), off(WearLog.Span(t, t + 8 * HOUR)))
    }

    /** The app has met the band, and knows it by its number. */
    private fun met(band: Int) = assertEquals(band, store.bandNumber("AA:BB:CC:DD:EE:0$band"))

    private fun read(from: Long, to: Long) = store.putMinutes(0, (t + from until t + to step 60).map { MinuteSample(it, heartRate = 60) })

    @Test
    fun `why nothing was read is told by the band that was worn`() {
        met(1)
        met(2)
        // One went to a drawer weeks before, when the other took its place.
        store.putUsage(listOf(lit(-20 * DAY, 0, TAKEN_OFF)), band = 1)
        val charge = Line(3, "3", t + 8 * HOUR, 2_880, "20,2,100,4,170,0")
        store.putUsage(listOf(lit(-20 * DAY, 0, PUT_ON), lit(8 * HOUR, 0, TAKEN_OFF), charge, lit(9 * HOUR, 0, PUT_ON), lit(20 * HOUR, 0, TAKEN_OFF)), band = 2)
        read(0, 8 * HOUR)
        read(9 * HOUR, 20 * HOUR)
        val charging = Stretch(t + 8 * HOUR, t + 9 * HOUR, Why.CHARGING, BandUse.Charge(t + 8 * HOUR, t + 8 * HOUR + 2_880, 20, 100, full = true))
        assertEquals(listOf(charging), store.missing(t, t + DAY))
        // It was read again on the next day: only then is it known that it wasn't waiting for a sync.
        read(DAY + 6 * HOUR, DAY + 7 * HOUR)
        assertEquals(listOf(charging, Stretch(t + 20 * HOUR, t + DAY, Why.OFF_WRIST)), store.missing(t, t + DAY))
        assertEquals(listOf(Stretch(t + DAY, t + DAY + 6 * HOUR, Why.OFF_WRIST)), store.missing(t + DAY, t + 2 * DAY))
    }

    @Test
    fun `a day in the middle of two weeks without the band is told too`() {
        met(1)
        store.putUsage(listOf(lit(0, 0, TAKEN_OFF), lit(14 * DAY, 0, PUT_ON)), band = 1)
        assertEquals(listOf(Stretch(t + 7 * DAY, t + 8 * DAY, Why.OFF_WRIST)), store.missing(t + 7 * DAY, t + 8 * DAY))
    }

    /** It goes by the clock of where the person is: midnight there, and not the one of the world's. */
    @Test
    fun `a night without sleep is explained by where the band was`() {
        val zone = ZoneId.of("America/Sao_Paulo")
        val day = LocalDate.of(2026, 12, 20)
        fun at(hour: Int, minute: Int = 0) = day.atStartOfDay(zone).toEpochSecond() + hour * HOUR + minute * 60 - t
        met(1)
        store.putUsage(listOf(lit(at(-60), 0, PUT_ON), lit(at(-2, 40), 0, TAKEN_OFF), lit(at(3, 30), 0, PUT_ON)), band = 1)
        assertEquals(Stretch(t + at(-2, 40), t + at(3, 30), Why.OFF_WRIST), store.whyNoNight(day, zone))
        assertEquals(null, store.whyNoNight(day.minusDays(1), zone))
        // For weeks in a drawer: every night of them.
        store.putUsage(listOf(lit(at(10), 0, TAKEN_OFF), lit(at(20 * 24), 0, PUT_ON)), band = 1)
        assertEquals(Why.OFF_WRIST, store.whyNoNight(day.plusDays(10), zone)?.why)
        val month = List(30) { day.plusDays(it.toLong()) }
        assertEquals(listOf(day) + month.subList(1, 20), store.whyNoNight(month, zone).keys.toList())
        // All of them at once: the bands, what this one noted, and a reading for each of the two times that it was off.
        fun questions(dates: List<LocalDate>): Long {
            val before = store.operations()
            store.whyNoNight(dates, zone)
            return (store.operations() - before) / 2
        }
        assertEquals(4, questions(month))
        assertEquals(0, questions(emptyList()))
    }

    @Test
    fun `what is missing is found without going through years of readings`() {
        met(1)
        store.putUsage(listOf(lit(-DAY, 0, TAKEN_OFF)), band = 1)
        read(5 * HOUR, 6 * HOUR)
        val asked = store.asked { assertEquals(listOf(Stretch(t, t + 5 * HOUR, Why.OFF_WRIST)), store.missing(t, t + DAY)) }
        val steps = asked.flatMap(store::plan)
        assertEquals("$steps", listOf("bands"), steps.filter { it.startsWith("SCAN") }.map { it.removePrefix("SCAN ").removePrefix("TABLE ").substringBefore(' ') })
        // Nothing was noted: nothing more to ask.
        assertEquals(2, store.asked { store.missing(t + 90 * DAY, t + 91 * DAY) }.size)
    }

    /** They go out in pieces, and one may end among lines of the same second that only a word tells apart. */
    @Test
    fun `thousands of lines go out whole, each once`() {
        store.writableDatabase.execSQL(
            "WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i + 1 FROM n WHERE i < 11999) INSERT INTO band_usage " +
                "SELECT 1, $t + i / 7000, 2, 'it''s ' || (10000 + i % 7000), 3, '1' FROM n",
        )
        val out = mutableListOf<Pair<Long, String>>()
        store.dump("band_usage", header = { }) {
            check(out.size < 12_000) { "the same lines again" }
            out += it.usageLine().run { at to code }
        }
        assertEquals(List(12_000) { t + it / 7_000 to "it's ${10_000 + it % 7_000}" }, out)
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

private const val HOUR = 3_600L
private const val DAY = 86_400L
private const val PUT_ON = 17
private const val TAKEN_OFF = 18

/** Takes away what schema 15 added, as in a database that an earlier version wrote. */
internal fun SQLiteDatabase.before15() {
    before16()
    execSQL("DROP TABLE band_usage")
}
