package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandOccurrence
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.AlertEpisode
import club.touchtech.openmemeband.protocol.activity.BandAlertKind.HIGH_HEART_RATE
import club.touchtech.openmemeband.protocol.activity.BandAlertKind.IRREGULAR_RHYTHM
import club.touchtech.openmemeband.protocol.activity.BandAlertKind.LOW_SPO2
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What a band noticed by itself, from its file to the day it is shown on. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthStoreAlertsTest {
    private lateinit var store: HealthStore
    private lateinit var ingest: HealthIngest

    private val zone = ZoneId.systemDefault()
    private val day = LocalDate.of(2026, 12, 10)
    private val midnight = day.atStartOfDay(zone).toEpochSecond()
    private val tz = zone.rules.getOffset(Instant.ofEpochSecond(midnight)).totalSeconds

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        reopen()
    }

    private fun reopen() {
        store = HealthStore(RuntimeEnvironment.getApplication())
        ingest = HealthIngest(store)
    }

    @After
    fun close() = store.close()

    private fun at(hour: Int, minute: Int = 0) = midnight + hour * 3_600L + minute * 60L

    /** Ten minutes of high pulse from [start] on. */
    private fun pulse(start: Long, vararg readings: Int) = BandOccurrence(1, start, start + 600, 100, readings.toList())

    /** The phone reads the [day]'s file with what the band has kept so far. */
    private fun read(vararg kept: BandOccurrence, day: LocalDate = this.day, band: Int = 1): ActivityFile =
        BandFiles.occurrences(day, kept.toList()).let { ActivityFile(it.id, it.raw, band) }.also {
            store.putRaw(it)
            ingest.ingest(it)
        }

    private fun on(day: LocalDate) = store.alerts(day.atStartOfDay(zone).toEpochSecond(), day.plusDays(1).atStartOfDay(zone).toEpochSecond())

    private fun rows(table: String): List<Map<String, String?>> = store.readableDatabase.rawQuery("SELECT * FROM $table ORDER BY 1, 2, 3", null).use { c ->
        fun text(i: Int) = if (c.getType(i) == android.database.Cursor.FIELD_TYPE_BLOB) c.getBlob(i).contentToString() else c.getString(i)
        buildList { while (c.moveToNext()) add((0 until c.columnCount).associate { c.getColumnName(it) to text(it) }) }
    }

    @Test
    fun `an hour of high pulse is one line on its day`() {
        read(pulse(at(14), 104, 118), pulse(at(14, 16), 101, 112), pulse(at(14, 32), 109, 125))
        assertEquals(listOf(AlertEpisode(HIGH_HEART_RATE, at(14), at(14, 42), 100, 101, 125, records = 3)), on(day))
        assertEquals(emptyList<AlertEpisode>(), on(day.minusDays(1)))
        assertEquals(emptyList<AlertEpisode>(), on(day.plusDays(1)))
        assertEquals("nothing left to read", 0, store.unparsedRawCount())
        assertEquals(3, store.counts()["band_alerts"])
    }

    @Test
    fun `each record is kept as the band said it`() {
        read(pulse(at(14), 104, 118, 109))
        read(BandOccurrence(5, at(15), at(15, 20)))
        assertEquals(
            listOf(
                mapOf(
                    "band" to "1", "kind" to "0", "start" to "${at(14)}", "end_ts" to "${at(14, 10)}", "tz" to "$tz",
                    "threshold" to "100", "lowest" to "104", "highest" to "118", "readings" to "3",
                ),
                mapOf(
                    "band" to "1", "kind" to "4", "start" to "${at(15)}", "end_ts" to "${at(15, 20)}", "tz" to "$tz",
                    "threshold" to null, "lowest" to null, "highest" to null, "readings" to "0",
                ),
            ),
            rows("band_alerts"),
        )
        assertEquals(listOf(HIGH_HEART_RATE to 118, IRREGULAR_RHYTHM to null), on(day).map { it.kind to it.highest })
    }

    @Test
    fun `the day's file comes again with more in it, or only with what is new`() {
        read(pulse(at(9), 104))
        read(pulse(at(9), 104), pulse(at(11), 121))
        assertEquals(listOf(104, 121), on(day).map { it.highest })
        // A band that drops what the phone has already read begins the file again.
        read(pulse(at(16), 131))
        assertEquals(listOf(104, 121, 131), on(day).map { it.highest })
        read(pulse(at(16), 131, 140).copy(end = at(16, 30)))
        assertEquals("the last it said of the same one", listOf(140 to at(16, 30)), on(day).drop(2).map { it.highest to it.end })
        assertEquals("the same file each time", 1, rows("raw_files").size)
    }

    @Test
    fun `an episode over midnight is of the day it began, whole`() {
        read(pulse(at(23, 40), 104), pulse(at(23, 56), 118))
        read(pulse(at(24, 12), 111), pulse(at(30), 102), day = day.plusDays(1))
        assertEquals(listOf(AlertEpisode(HIGH_HEART_RATE, at(23, 40), at(24, 22), 100, 104, 118, records = 3)), on(day))
        assertEquals(listOf(at(30)), on(day.plusDays(1)).map { it.start })
        assertEquals("a week has each of them once", 2, store.alerts(at(-48), at(120)).size)
        assertEquals("the day's last second is still its own", 1, store.alerts(at(23, 40), at(23, 40) + 1).size)
        assertEquals(0, store.alerts(at(23, 40) + 1, at(30)).size)
        assertEquals(0, store.alerts(at(23), at(23, 40)).size)
    }

    @Test
    fun `what two bands kept at the same time takes nothing from either`() {
        read(pulse(at(10), 104))
        read(pulse(at(10), 122), band = 2)
        assertEquals(listOf("1", "2"), rows("band_alerts").map { it["band"] })
        assertEquals(listOf(AlertEpisode(HIGH_HEART_RATE, at(10), at(10, 10), 100, 104, 122, records = 2)), on(day))
    }

    @Test
    fun `reading the files again keeps what no file has any more`() {
        read(pulse(at(9), 104), pulse(at(11), 121))
        read(pulse(at(16), 131))
        read(BandOccurrence(3, at(12), at(12, 11), 90, listOf(88, 84)))
        val before = rows("band_alerts")
        assertEquals(4, before.size)
        assertEquals(2, store.rebuild(ingest::ingest))
        assertEquals(before, rows("band_alerts"))
        store.rebuild { }
        assertEquals(before, rows("band_alerts"))
    }

    @Test
    fun `a layout this version can't read is kept for one that can`() {
        val file = BandFiles.occurrences(day, listOf(pulse(at(9), 104)))
        val newer = file.raw.copyOf().also { it[5] = 3 }
        ActivityFile(ActivityFile.parse(newer).id, newer).let {
            store.putRaw(it)
            ingest.ingest(it)
        }
        assertEquals(emptyList<AlertEpisode>(), on(day))
        assertEquals(1, store.unparsedRawCount())
    }

    @Test
    fun `an update finds in the stored files what the version before kept without reading`() {
        read(pulse(at(14), 104, 118))
        read(BandOccurrence(3, at(12), at(12, 11), 90, listOf(88, 84)))
        val whole = rows("band_alerts")
        val path = store.writableDatabase.path
        store.close()
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.before14()
            it.execSQL("UPDATE raw_files SET parsed = -1, note = 'no parser'")
            it.version = 13
        }
        reopen()
        val files = rows("raw_files")
        assertEquals(emptyList<AlertEpisode>(), on(day))
        assertEquals(2, files.size)

        assertEquals(2, store.readAlertFiles(ingest::ingest))

        assertEquals(whole, rows("band_alerts"))
        assertEquals(listOf(LOW_SPO2, HIGH_HEART_RATE), on(day).map { it.kind })
        assertEquals("the files themselves stay", files.map { it - "parsed" - "note" }, rows("raw_files").map { it - "parsed" - "note" })
        assertTrue(rows("raw_files").all { it["parsed"] == "1" && it["note"] == null })
        assertEquals("again changes nothing", 2, store.readAlertFiles(ingest::ingest))
        assertEquals(whole, rows("band_alerts"))
    }

    @Test
    fun `it knows what one band noticed since a moment`() {
        read(BandOccurrence(5, at(9), at(9, 20)))
        assertTrue(store.noticed(IRREGULAR_RHYTHM, band = 1, since = at(9)))
        assertTrue(store.noticed(IRREGULAR_RHYTHM, band = 1, since = at(8)))
        assertFalse("it had begun before", store.noticed(IRREGULAR_RHYTHM, band = 1, since = at(9) + 1))
        assertFalse("that was another band", store.noticed(IRREGULAR_RHYTHM, band = 2, since = at(8)))
        assertFalse("that was another thing", store.noticed(HIGH_HEART_RATE, band = 1, since = at(8)))
    }

    @Test
    fun `only the files of occurrences are read again`() {
        store.putRaw(BandFiles.sleep(listOf(BandSleep(at(1), listOf(1 to 60, 2 to 30)))))
        read(pulse(at(14), 104))
        val asked = mutableListOf<String>()
        assertEquals(1, store.readAlertFiles { asked += it.key })
        assertEquals(listOf(BandFiles.occurrences(day, listOf(pulse(at(14), 104))).key), asked)
    }
}

/** Takes away what schema 14 added, as in a database that an earlier version wrote. */
internal fun SQLiteDatabase.before14() {
    before16()
    execSQL("DROP TABLE band_alerts")
}
