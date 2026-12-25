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

    // --- beside what other apps tell ---

    private fun theirs(time: String, kg: Double, app: String = "com.scale") = ExternalRow("$app $time", "weight", at(time), at(time), null, kg, app = app)

    @Test
    fun `each measure that other apps tell too comes in their form, without what the device couldn't tell`() {
        put(weighing("24T07:05", 7), BodyReading(LocalDateTime.parse("2026-12-25T07:10:00"), 79.6, null, null, null, null, null, number = 8), pressure("24T07:08"))
        fun rows(kind: String, limit: Int = 9) = store.ownRows(kind, 0, Long.MAX_VALUE, limit).map { row ->
            assertEquals(listOf(kind, row.start, -10_800), listOf(row.kind, row.end, row.tz))
            listOf(row.app, row.start, row.value, row.value2)
        }
        assertEquals(listOf(listOf("omron:scale", at("25T07:10"), 79.6, null), listOf("omron:scale", at("24T07:05"), 80.05, null)), rows("weight"))
        assertEquals(listOf(listOf("omron:scale", at("24T07:05"), 28.1, null)), rows("body_fat"))
        assertEquals("the last one that tells it", rows("body_fat"), rows("body_fat", limit = 1))
        assertEquals(listOf(listOf("omron:scale", at("24T07:05"), 1717.0, null)), rows("bmr"))
        assertEquals(listOf(listOf("omron:monitor", at("24T07:08") + 7, 121.0, 78.0)), rows("pressure"))
        assertEquals("no device of these measures it", emptyList<Any>(), rows("height"))
    }

    /** Beats out of rhythm are no mistake in how it was taken: that one counts in an average. */
    @Test
    fun `a pressure comes with its pulse and with what the monitor warned about, and a weighing with none of that`() {
        fun press(minute: Int, moved: Boolean = false, irregular: Boolean = false, cuffWell: Boolean = true, wristWell: Boolean = true) =
            PressureReading(LocalDateTime.of(2026, 12, 24, 7, minute), 121, 78, 60 + minute, moved, irregular, cuffWell, wristWell)
        put(
            press(1), press(2, moved = true), press(3, irregular = true), press(4, cuffWell = false), press(5, wristWell = false), press(6, moved = true, irregular = true),
            weighing("24T07:06", 7),
        )
        val told = store.ownRows("pressure", 0, Long.MAX_VALUE)
        assertEquals(listOf(66.0, 65.0, 64.0, 63.0, 62.0, 61.0), told.map { it.value3 })
        assertEquals(listOf(true, true, true, false, true, false), told.map { it.badlyTaken })
        assertEquals(listOf(true, false, false, true, false, false), told.map { it.irregular })
        assertEquals(listOf(true, true, true, true, true, false), told.map { it.warned })
        assertEquals(listOf(null, false), store.ownRows("weight", 0, Long.MAX_VALUE).single().let { listOf(it.value3, it.warned) })
        assertEquals("beside those of other apps too", listOf(true), store.measured("pressure", 0, Long.MAX_VALUE, limit = 1).map { it.badlyTaken })
    }

    private fun same(own: ExternalRow, other: ExternalRow) = other in Measurements(own.kind, listOf(own))

    @Test
    fun `a weight that another app rounds is the same one, up or down, and a tenth more or less is another`() {
        val time = "24T07:05"
        for (twentieths in 400..3_000) {
            val own = theirs(time, twentieths / 20.0, "omron:scale")
            fun told(by: Int) = same(own, theirs(time, (twentieths + by) / 20.0))
            assertEquals("${own.value} kg", listOf(false, true, true, true, false), (-2..2).map(::told))
        }
    }

    @Test
    fun `a time that another app rounds to the minute is the same one, up or down, and a minute more or less is another`() {
        val own = theirs("24T07:05", 80.0, "omron:monitor").let { it.copy(kind = "pressure", start = it.start + 41) }
        fun told(seconds: Int) = same(own, own.copy(start = own.start + seconds, app = "com.cuff"))
        assertEquals(listOf(true, true, true, true, true), listOf(-59, -41, 0, 19, 59).map(::told))
        assertEquals(listOf(false, false), listOf(-60, 60).map(::told))
    }

    @Test
    fun `they and those of other apps are one list, each measurement once, and of two from the same moment the own one comes first`() {
        put(weighing("22T07:05", 6, kg = 81.0), weighing("24T07:05", 7))
        store.putExternal(listOf(theirs("21T07:05", 82.0), theirs("22T07:05", 81.4), theirs("23T07:05", 80.5), theirs("24T07:05", 80.0)), 1)
        fun list(limit: Int = 9, others: Boolean = true) = store.measured("weight", at("22T00:00"), at("25T00:00"), limit, others).map { it.value }
        assertEquals("80 is what the other app made of 80.05, and 81.4 is somebody stepping on again", listOf(80.05, 80.5, 81.0, 81.4), list())
        assertEquals(listOf(80.05, 80.5), list(limit = 2))
        assertEquals(listOf(80.05, 81.0), list(others = false))
        assertEquals("all that each of them has", listOf(80.05, 80.0, 80.5, 81.0, 81.4), store.recorded("weight", at("22T00:00"), at("25T00:00")).map { it.value })
    }

    @Test
    fun `however many apps repeat the own ones, as many come as were asked for`() {
        fun kg(day: Int) = 60.0 + day
        for (day in 20..24) put(weighing("${day}T07:05", day, kg(day)))
        val repeated = (20..24).flatMap { day -> listOf("com.one", "com.two", "com.three").map { theirs("${day}T07:05", kg(day), it) } }
        store.putExternal(repeated + (11..19).map { theirs("${it}T07:05", kg(it)) }, 1)
        assertEquals((16..24).reversed().map(::kg), store.measured("weight", 0, Long.MAX_VALUE, limit = 9).map { it.value })
        assertEquals("there are no more", 14, store.measured("weight", 0, Long.MAX_VALUE, limit = 15).size)
    }

    /** An app that copies what another one wrote, as many do, some seconds later or by the minute. */
    @Test
    fun `what two other apps tell is there once too, and what one of them tells twice was measured twice`() {
        fun later(seconds: Int, row: ExternalRow) = row.copy(uid = "${row.uid} $seconds", start = row.start + seconds, end = row.end + seconds)
        val first = listOf(theirs("22T07:05", 80.0, "com.a"), later(20, theirs("22T07:05", 80.0, "com.b")))
        val again = listOf(theirs("23T07:05", 80.0, "com.a"), later(20, theirs("23T07:05", 80.0, "com.a")))
        val both = listOf(later(20, theirs("24T07:05", 80.0, "com.a")), theirs("24T07:05", 80.0, "com.b"))
        store.putExternal(first + again + both, 1)
        fun list(limit: Int = 9) = store.measured("weight", 0, Long.MAX_VALUE, limit).map { it.app to it.start - at("22T07:05") }
        val once = listOf("com.a" to 172_820L, "com.a" to 86_420L, "com.a" to 86_400L, "com.b" to 20L)
        assertEquals("the later of the two stays", once, list())
        assertEquals("however many were asked for", once.indices.map { once.take(it + 1) }, once.indices.map { list(it + 1) })
        put(weighing("22T07:05", 6, kg = 80.0))
        assertEquals("and the own one before both", listOf("com.a", "com.a", "com.a", "omron:scale"), list().map { it.first })
    }

    @Test
    fun `of two apps that tell the same moment the name decides, whichever was read first`() {
        val moment = listOf("com.b", "com.a", "com.c").map { theirs("24T07:05", 80.0, it) }
        store.putExternal(moment, 1)
        assertEquals(listOf("com.a"), store.measured("weight", 0, Long.MAX_VALUE).map { it.app })
        store.putExternal(moment.sortedBy { it.app }, 2)
        assertEquals(listOf(1, 2, 9).map { listOf("com.a") }, listOf(1, 2, 9).map { limit -> store.measured("weight", 0, Long.MAX_VALUE, limit).map { it.app } })
    }

    /** For those nobody worked out how near two numbers have to be to be one measurement. */
    @Test
    fun `of what no own device measures nothing is left out`() {
        val rows = listOf("com.a", "com.b").map { ExternalRow(it, "glucose", at("24T07:05"), at("24T07:05"), null, 92.0, app = it) }
        assertEquals(rows, rows.once("glucose"))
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

/** Takes away what schema 17 and the later ones added, as in a database that an earlier version wrote. */
internal fun SQLiteDatabase.before17() {
    before18()
    listOf("body_readings", "pressure_readings").forEach { execSQL("DROP TABLE $it") }
}
