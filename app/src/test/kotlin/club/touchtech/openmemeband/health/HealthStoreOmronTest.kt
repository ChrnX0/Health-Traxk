package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the person's own scale and blood pressure monitor measured, in the database. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthStoreOmronTest {
    private lateinit var store: HealthStore

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private val home = ZoneId.of("America/Sao_Paulo")

    /** On the device that is in use, and by another of the people whom it knows. */
    private val me = OmronOwner("5f1c09aa", 0)
    private val another = me.copy(person = 1)

    private fun at(time: String): Long = OffsetDateTime.parse("2026-12-$time:00-03:00").toEpochSecond()

    private fun weighing(time: String, number: Int, kg: Double = 80.05) =
        BodyReading(LocalDateTime.parse("2026-12-$time:00"), kg, fat = 28.1, muscle = 31.9, visceral = 11, bmr = 1717, bmi = 27.0, number = number)

    private fun pressure(time: String, systolic: Int = 121) =
        PressureReading(LocalDateTime.parse("2026-12-$time:07"), systolic, 78, 61, moved = false, irregular = true, cuffWell = true, wristWell = false)

    private fun put(vararg readings: OmronReading, of: OmronOwner = me, zone: ZoneId = home) =
        store.putOmron(readings.mapIndexed { place, it -> OmronRecord(place, byteArrayOf(place.toByte(), 0x7F, -1), it) }, of, zone)

    private fun weighings() = store.bodyReadings(0, Long.MAX_VALUE).map { it.reading }
    private fun pressures() = store.pressureReadings(0, Long.MAX_VALUE).map { it.reading }

    @Test
    fun `a measurement comes back whole, at the phone's hour and with the bytes that it came in`() {
        val bare = BodyReading(LocalDateTime.parse("2026-12-23T07:10:00"), 79.6, null, null, null, null, null, number = 40_000)
        assertEquals(3, put(bare, weighing("24T07:05", 7), pressure("24T07:08")))
        assertEquals(listOf(weighing("24T07:05", 7), bare), weighings())
        assertEquals(listOf(pressure("24T07:08")), pressures())
        val kept = store.bodyReadings(at("24T00:00"), at("25T00:00")).single()
        assertEquals(listOf(at("24T07:05"), -10_800L), listOf(kept.at, kept.tz.toLong()))
        assertEquals(at("24T07:08") + 7, store.pressureReadings(0, Long.MAX_VALUE).single().at)
        assertEquals(
            listOf("017fff", "027fff"),
            listOf("body_readings WHERE bmi NOT NULL", "pressure_readings").map { from ->
                store.readableDatabase.rawQuery("SELECT raw FROM $from", null).use { it.moveToFirst(); it.getString(0) }
            },
        )
    }

    @Test
    fun `they come newest first, only those of the time asked for, and no more than asked for`() {
        put(weighing("20T07:00", 1), weighing("21T07:00", 2), weighing("22T07:00", 3), pressure("20T08:00"), pressure("21T08:00"))
        assertEquals(listOf(3, 2, 1), weighings().map { it.number })
        assertEquals(listOf(2), store.bodyReadings(at("21T07:00"), at("22T07:00")).map { it.reading.number })
        assertEquals(listOf(3, 2), store.bodyReadings(0, Long.MAX_VALUE, limit = 2).map { it.reading.number })
        assertEquals(listOf(21), store.pressureReadings(0, Long.MAX_VALUE, limit = 1).map { it.reading.at.dayOfMonth })
    }

    @Test
    fun `reading the device again is no news, also from another time zone`() {
        put(weighing("24T07:05", 7), pressure("24T07:08"))
        val before = store.changes.value
        assertEquals(0, put(weighing("24T07:05", 7), pressure("24T07:08"), zone = ZoneId.of("Europe/Lisbon")))
        assertEquals("nobody has to read the screens again", before, store.changes.value)
        assertEquals(listOf(at("24T07:05")), store.bodyReadings(0, Long.MAX_VALUE).map { it.at })
        assertEquals(1, put(weighing("24T07:05", 7), weighing("25T07:05", 8)))
        assertTrue(store.changes.value > before)
    }

    @Test
    fun `two weighings in the same minute are two`() {
        assertEquals(2, put(weighing("24T07:05", 7), weighing("24T07:05", 8, kg = 80.1)))
        assertEquals(listOf(8, 7), weighings().map { it.number })
    }

    // --- deleting ---

    @Test
    fun `a deleted one doesn't come back when the device is read again, and the others stay`() {
        put(weighing("24T07:05", 7), weighing("24T07:05", 8), pressure("24T07:05"), pressure("24T09:00"))
        val wrong = store.bodyReadings(0, Long.MAX_VALUE).last()
        store.deleteOmron(OmronModel.SCALE, wrong.id)
        store.deleteOmron(OmronModel.PRESSURE, store.pressureReadings(0, Long.MAX_VALUE).first().id)
        assertEquals(0, put(weighing("24T07:05", 7), weighing("24T07:05", 8), pressure("24T07:05"), pressure("24T09:00")))
        assertEquals(listOf(8), weighings().map { it.number })
        assertEquals(listOf(7), pressures().map { it.at.hour })
        val before = store.changes.value
        store.deleteOmron(OmronModel.SCALE, wrong.id)
        assertEquals("it was gone already", before, store.changes.value)
    }

    @Test
    fun `those of a stretch of time go together, and are counted before`() {
        put(weighing("20T07:00", 1), weighing("24T00:00", 6), weighing("24T23:59", 7), pressure("20T08:00"), pressure("24T07:08"), pressure("24T09:00"))
        val day = at("24T00:00")..at("24T23:59")
        assertEquals("the first and the last second count", 4, store.countOmronRange(day.first, day.last))
        assertEquals(4, store.deleteOmronRange(day.first, day.last))
        assertEquals(0, store.countOmronRange(day.first, day.last))
        assertEquals(0, put(weighing("24T00:00", 6), weighing("24T23:59", 7), pressure("24T07:08"), pressure("24T09:00")))
        assertEquals(
            "each device's are remembered as its own, for a later version that has to tell them apart", mapOf(4 to 2, 5 to 2),
            store.readableDatabase.rawQuery("SELECT kind, COUNT(*) FROM deleted_records GROUP BY kind", null).use { c -> c.map { it.getInt(0) to it.getInt(1) } }.toMap(),
        )
        assertEquals(listOf(1) to listOf(20), weighings().map { it.number } to pressures().map { it.at.dayOfMonth })
    }

    @Test
    fun `when it turns out that they are another person's only those go, and they come again if it was wrong`() {
        put(weighing("20T07:05", 3), of = OmronOwner("theonebefore", 1))
        put(weighing("24T07:05", 7), weighing("25T07:05", 8), pressure("24T07:08"))
        store.deleteOmron(OmronModel.SCALE, store.bodyReadings(0, Long.MAX_VALUE).first().id)
        assertEquals("they are the person's", 0, store.countOmronOfOthers(OmronModel.SCALE, me))
        assertEquals(1, store.countOmronOfOthers(OmronModel.SCALE, another))
        assertEquals(1, store.forgetOmronOfOthers(OmronModel.SCALE, another))
        put(weighing("24T19:00", 2, kg = 61.0), of = another)
        assertEquals("what another scale measured has nothing to do with it", listOf(2, 3), weighings().map { it.number })
        assertEquals(1, pressures().size)

        assertEquals(1, store.forgetOmronOfOthers(OmronModel.SCALE, me))
        assertEquals("the one that the person deleted stays out", 1, put(weighing("24T07:05", 7), weighing("25T07:05", 8)))
        val before = store.changes.value
        assertEquals(0, store.forgetOmronOfOthers(OmronModel.SCALE, me))
        assertEquals(before, store.changes.value)
    }

    @Test
    fun `deleting the band's sleep, workouts and CPAP leaves them alone`() {
        put(weighing("24T07:05", 7), pressure("24T07:08"))
        store.deleteSleepRange(0, Long.MAX_VALUE)
        store.deleteWorkoutsRange(0, Long.MAX_VALUE)
        store.deleteCpapRange(0, at("31T00:00"))
        store.forgetExternals()
        assertEquals(1 to 1, weighings().size to pressures().size)
    }

    // --- an app installed before ---

    @Test
    fun `an app from before them gets their tables and keeps all the rest`() {
        store.putExternal(listOf(ExternalRow("w", "weight", at("20T07:00"), at("20T07:00"), null, 81.2, app = "com.scale")), 1)
        val path = store.writableDatabase.path
        store.close()
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.before17()
            it.version = 16
        }
        store = HealthStore(RuntimeEnvironment.getApplication())
        assertEquals(mapOf("weight" to 1), store.externalCounts())
        assertEquals(2, put(weighing("24T07:05", 7), pressure("24T07:08")))
        assertEquals(HealthStore.SCHEMA_VERSION, store.readableDatabase.version)
    }
}

/** Takes away what schema 17 added, as in a database that an earlier version wrote. */
internal fun SQLiteDatabase.before17() = listOf("body_readings", "pressure_readings").forEach { execSQL("DROP TABLE $it") }
