package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.BandMotion
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import kotlin.concurrent.thread
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * One phone that knows more than one band. Nothing in a band's file says whose it is, and all of them date a day at the same midnight.
 * Here the phone reads their files in many orders, and the day must come out as each page shows it. JUnit 4, for Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthStoreBandsTest {
    private lateinit var store: HealthStore
    private lateinit var ingest: HealthIngest

    private val zone = ZoneId.systemDefault()
    private val day = LocalDate.of(2026, 12, 10)
    private val midnight = day.atStartOfDay(zone).toEpochSecond()
    private val tz = zone.rules.getOffset(java.time.Instant.ofEpochSecond(midnight)).totalSeconds

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
        ingest = HealthIngest(store)
    }

    @After
    fun close() = store.close()

    private fun startAgain() {
        close()
        open()
    }

    private fun at(hour: Int, minute: Int = 0) = midnight + hour * 3_600L + minute * 60L

    /** A band by the number the phone gave it, with what it has written down of the day. */
    private inner class Band(val number: Int) {
        private val minutes = TreeMap<Long, BandMinute>()
        private var sent = 0L
        var resting = 0
        var standing = 0

        /** 80 steps, 4 kcal and 60 m in each of [count] minutes from [hour] on, under a sleeve. */
        fun walks(hour: Int, count: Int, each: BandMinute = BandMinute(steps = 80, kcal = 4, meters = 60, heartRate = 110, light = 40, movement = 3_100)) = apply {
            repeat(count) { minutes[at(hour, it)] = each }
        }

        /** Off the wrist, by a window: zeros in every minute of these hours, but for the light and the 12 steps of being picked up once. */
        fun lies(from: Int = 0, until: Int = 24, picked: Int? = null) = apply {
            for (minute in at(from) until at(until) step 60) minutes[minute] = BandMinute(light = 900)
            picked?.let { minutes[at(it)] = BandMinute(steps = 12, light = 900, movement = 700) }
        }

        /** It loses what it had written down and counts the day from zero again. */
        fun startsOver() = apply { minutes.clear() }

        /** The phone reads the day's summary and then the minutes since the last time, as a sync does. */
        fun read() = apply {
            take(BandFiles.summary(day, minutes, resting, standing))
            val new = minutes.tailMap(sent)
            if (new.isEmpty()) return@apply
            take(BandFiles.details(new))
            sent = minutes.lastKey() + 60
        }

        private fun take(file: ActivityFile) = ActivityFile(file.id, file.raw, number).let {
            store.putRaw(it)
            ingest.ingest(it)
        }

        /** The day's summary by itself, saying only what [summary] has. */
        fun says(summary: DailySummary, receivedAt: Long = at(23)) = store.putSummary(summary, receivedAt, number)
    }

    private val blank = DailySummary(midnight, tz)

    /** The day as every page and export has it. */
    private fun shown(): DayShown = store.daysShown(zone, today = day).single()

    private fun assertDay(steps: Int, kcal: Int, meters: Int, whence: String = "") =
        assertEquals(whence, listOf(steps, kcal, meters), shown().run { listOf(this.steps, activeKcal, distanceM) })

    private fun rows(table: String): List<Map<String, String?>> = store.readableDatabase.rawQuery("SELECT * FROM $table ORDER BY 1, 2", null).use { c ->
        fun text(i: Int) = if (c.getType(i) == android.database.Cursor.FIELD_TYPE_BLOB) c.getBlob(i).contentToString() else c.getString(i)
        buildList { while (c.moveToNext()) add((0 until c.columnCount).associate { c.getColumnName(it) to text(it) }) }
    }

    private fun <T> List<T>.orders(): List<List<T>> = if (size < 2) listOf(this) else flatMap { first -> (this - first).orders().map { listOf(first) + it } }

    // --- steps, calories and distance ---

    @Test
    fun `a band on the desk takes nothing from a finished day, whichever is read first`() {
        for (wornFirst in listOf(true, false)) {
            val worn = Band(1).walks(10, 100).apply { resting = 52; standing = 0b11 shl 10 }
            val desk = Band(2).lies(picked = 15)
            (if (wornFirst) listOf(worn, desk) else listOf(desk, worn)).forEach { it.read() }
            assertDay(8_012, 400, 6_000, "the one on the wrist first: $wornFirst")
            assertEquals(listOf(52, 110, 2), shown().run { listOf(restingHr, avgHr, standingHours) })
            startAgain()
        }
    }

    @Test
    fun `read in turns all day long, the day grows by what each band saw`() {
        val worn = Band(1).walks(9, 25)
        val desk = Band(2).lies(0, 12, picked = 11)
        worn.read()
        assertDay(2_000, 100, 1_500)
        desk.read()
        assertDay(2_012, 100, 1_500)
        worn.walks(14, 50).read()
        assertDay(6_012, 300, 4_500)
        desk.lies(12, 16).read()
        assertDay(6_012, 300, 4_500)
        worn.walks(18, 25).read()
        desk.lies(16, 24).read()
        assertDay(8_012, 400, 6_000)
    }

    @Test
    fun `a band changed for another at midday and back again counts what each was worn for`() {
        val first = Band(1).walks(8, 25)
        val second = Band(2)
        first.read()
        second.walks(12, 75).read()
        assertDay(8_000, 400, 6_000)
        first.walks(20, 10).read()
        assertDay(8_800, 440, 6_600)
        second.walks(22, 5).read()
        assertDay(9_200, 460, 6_900)
    }

    @Test
    fun `a walk that two bands counted at once is one walk`() {
        for (order in listOf(1, 2).orders()) {
            val bands = mapOf(1 to Band(1).walks(10, 100), 2 to Band(2).walks(10, 100, BandMinute(steps = 79, kcal = 4, meters = 59, heartRate = 108)))
            order.forEach { bands.getValue(it).read() }
            assertDay(8_000, 400, 6_000, "read in the order $order")
            startAgain()
        }
    }

    @Test
    fun `a band that starts over keeps what it had counted, with another beside it`() {
        val worn = Band(1).walks(9, 50)
        val desk = Band(2).lies(0, 12, picked = 11)
        worn.read()
        desk.read()
        worn.startsOver().walks(15, 25).read()
        assertDay(6_012, 300, 4_500)
        desk.lies(12, 18).read()
        assertDay(6_012, 300, 4_500)
        worn.walks(18, 25).read()
        assertDay(8_012, 400, 6_000)
    }

    @Test
    fun `what a band says it has counted since its last file adds to the day, whichever was read last`() {
        fun now(band: Int, steps: Int) = Counted(day, at(22), RealtimeStats(steps, null, null, null, band))
        for (order in listOf(1, 2).orders()) {
            val bands = mapOf(1 to Band(1).walks(8, 25), 2 to Band(2).walks(12, 75))
            order.forEach { bands.getValue(it).read() }
            for (counted in listOf(now(1, 2_000 + 40), now(2, 6_000 + 40))) {
                val shown = store.daysShown(zone, mapOf(day to counted), day).single()
                assertEquals("read in the order $order, and band ${counted.stats.band} speaks", 8_040, shown.steps)
            }
            startAgain()
        }
    }

    @Test
    fun `a zero right after a reconnection is no new start, with another band beside it either`() {
        val worn = Band(1).walks(9, 100)
        worn.read()
        Band(2).lies(picked = 15).read()
        worn.says(blank.copy(steps = 0, activeKcal = 0))
        assertDay(8_012, 400, 6_000)
        worn.walks(20, 5).read()
        assertDay(8_412, 420, 6_300)
    }

    @Test
    fun `an import that knew more of the day stays, whichever comes first`() {
        fun import() = store.importBatch { it.day(midnight, tz, listOf(9_000, 450) + List(11) { null }) }
        for (order in listOf("import", "worn", "desk").orders()) {
            val worn = Band(1).walks(10, 100)
            val desk = Band(2).lies(picked = 15)
            // Both bands sync once more in the end.
            for (next in order + listOf("worn", "desk")) if (next == "import") import() else if (next == "worn") worn.read() else desk.read()
            assertEquals("$order", listOf(9_000, 450), shown().run { listOf(steps, activeKcal) })
            startAgain()
        }
    }

    // --- the day's other figures ---

    @Test
    fun `whatever order three bands are read in, the day is the same`() {
        fun bands() = listOf(
            Band(1).walks(8, 40, BandMinute(80, 4, 60, heartRate = 120, spo2 = 97, stress = 30)).apply { resting = 55; standing = 0b111 shl 8 },
            Band(2).walks(15, 30, BandMinute(90, 5, 70, heartRate = 150, spo2 = 93, stress = 60)).apply { resting = 51; standing = 0b110 shl 14 },
            Band(3).lies(picked = 12),
        )
        // Whose counters the row has depends on who came last, and so must nothing else.
        fun day() = rows("summaries").single().filterKeys { !it.endsWith("_band") && !it.endsWith("_offset") && it != "band" }
        val seen = listOf(0, 1, 2).orders().associateWith { order ->
            val bands = bands()
            order.forEach { bands[it].read() }
            (day() to shown()).also { startAgain() }
        }
        seen.forEach { (order, day) -> assertEquals("read in the order $order", seen.values.first(), day) }
        val (row, shown) = seen.values.first()
        assertEquals(listOf(40 * 80 + 30 * 90 + 12, 40 * 4 + 30 * 5, 40 * 60 + 30 * 70), listOf(shown.steps, shown.activeKcal, shown.distanceM))
        assertEquals(listOf(51, 5), listOf(shown.restingHr, shown.standingHours))
        assertEquals(listOf("150", "120", "97", "93", "60", "30"), listOf("max_hr", "min_hr", "max_spo2", "min_spo2", "max_stress", "min_stress").map { row[it] })
        assertEquals(listOf(at(15), at(8), at(8), at(15)).map { "$it" }, listOf("max_hr_ts", "min_hr_ts", "max_spo2_ts", "min_spo2_ts").map { row[it] })
        // Two bands with an average each: only the minutes know the day's.
        assertEquals(listOf(133, 95, 43), listOf(shown.avgHr, shown.avgSpo2, shown.avgStress))
    }

    @Test
    fun `what only an import knows of a day stays when two bands sync after it`() {
        val figures = listOf(52, 71, 48, 165, 33, 5, 88, 96, 90, 99, 0b111)
        val training = listOf(80, 400, 3, 120, 10, 20, 5, 1, 30)
        val columns = listOf(
            "resting_hr", "avg_hr", "min_hr", "max_hr", "avg_stress", "min_stress", "max_stress", "avg_spo2", "min_spo2", "max_spo2", "standing_mask",
            "load_day", "load_week", "load_level", "vitality_total", "vitality_low", "vitality_medium", "vitality_high", "vitality_suggest_type", "vitality_suggest_min",
        )
        for (order in listOf("import", "worn", "desk").orders()) {
            for (next in order + listOf("worn", "desk")) when (next) {
                "import" -> store.importBatch {
                    it.day(midnight, tz, listOf(null, null) + figures)
                    it.dayTraining(midnight, tz, training)
                }
                "worn" -> Band(1).says(blank.copy(steps = 8_000, activeKcal = 400))
                else -> Band(2).says(blank.copy(steps = 12, activeKcal = 0))
            }
            val row = rows("summaries").single()
            assertEquals("$order", (figures + training).map { "$it" }, columns.map { row[it] })
            startAgain()
        }
    }

    @Test
    fun `an average that an import gave a day of two bands stays, whatever comes later`() {
        fun average() = rows("summaries").single()["avg_hr"]
        Band(1).says(blank.copy(avgHr = 64))
        Band(2).says(blank.copy(avgHr = 90))
        assertNull("neither band's is the day's", average())
        store.importBatch { it.day(midnight, tz, listOf(null, null, null, 71) + List(9) { null }) }
        Band(1).says(blank.copy(avgHr = 66))
        assertEquals("71", average())
        store.rebuild(ingest::ingest)
        assertEquals("71", average())
    }

    @Test
    fun `an average from the only band that was worn is the day's`() {
        val worn = Band(1)
        worn.says(blank.copy(steps = 5_000, activeKcal = 200, avgHr = 64, avgStress = 28, avgSpo2 = 96))
        Band(2).lies(picked = 15).read()
        assertEquals(listOf(64, 28, 96), shown().run { listOf(avgHr, avgStress, avgSpo2) })
    }

    @Test
    fun `vitality and training load come whole from the band that knows most of them`() {
        val worn = blank.copy(
            vitalityTotal = 120, vitalityLow = 10, vitalityMedium = 20, vitalityHigh = 5, vitalitySuggestedType = 1, vitalitySuggestedMin = 30,
            trainingLoadDay = 80, trainingLoadWeek = 400, trainingLoadLevel = 3, fitnessStatus = 4, fitnessLevel = 60, fatigueLevel = 40, trainingStress = 20,
        )
        val desk = blank.copy(
            vitalityTotal = 7, vitalityLow = 0, vitalityMedium = 0, vitalityHigh = 0, vitalitySuggestedType = 0, vitalitySuggestedMin = 45,
            trainingLoadDay = 0, trainingLoadWeek = 12, trainingLoadLevel = 1, fitnessStatus = 1, fitnessLevel = 50, fatigueLevel = 44, trainingStress = 6,
        )
        for (order in listOf(1 to worn, 2 to desk).orders() + listOf(1 to desk, 2 to worn).orders()) {
            order.forEach { (band, says) -> Band(band).says(says) }
            val row = rows("summaries").single()
            assertEquals(
                "read in the order ${order.map { (band, says) -> band to says.vitalityTotal }}",
                listOf(120, 35, 10, 20, 5, 1, 30, 80, 400, 3, 4, 60, 40, 20).map { "$it" },
                listOf(
                    "vitality_total", "vitality_today", "vitality_low", "vitality_medium", "vitality_high", "vitality_suggest_type", "vitality_suggest_min",
                    "load_day", "load_week", "load_level", "fitness_status", "fitness_level", "fatigue_level", "training_stress",
                ).map { row[it] },
            )
            startAgain()
        }
    }

    @Test
    fun `the time to recover is that of the band whose count ends last`() {
        for (order in listOf(1, 2).orders()) {
            order.forEach { band -> if (band == 1) Band(1).says(blank.copy(recoveryHours = 30), at(9)) else Band(2).says(blank.copy(recoveryHours = 2), at(20)) }
            val seen = store.summary(day)!!
            assertEquals("read in the order $order", 30 to at(9), seen.recoveryHours to seen.updatedAt)
            startAgain()
        }
    }

    @Test
    fun `a band on the desk doesn't call a walk rest`() {
        val walk = MinuteSample(at(10), steps = 80, distanceM = 60, activeKcal = 4, totalKcal = 5, heartRate = 130, intensity = 4)
        val desk = MinuteSample(at(10), steps = 0, distanceM = 0, activeKcal = 0, totalKcal = 1, intensity = 7)
        // Also when the pulse couldn't be read, and on a bike, which makes no steps.
        for (worn in listOf(walk, walk.copy(heartRate = null), walk.copy(steps = 0, distanceM = 0))) {
            for (order in listOf(worn, desk).orders()) {
                order.forEach { store.putMinutes(tz, listOf(it)) }
                val row = rows("minutes").single()
                assertEquals(
                    "$order", worn.run { listOf(steps, distanceM, activeKcal, totalKcal, heartRate, intensity) }.map { it?.toString() },
                    listOf("steps", "distance", "active_kcal", "total_kcal", "hr", "intensity").map { row[it] },
                )
                startAgain()
            }
        }
        // What it says of a minute that nobody else saw counts, and so does a band that felt a pulse.
        store.putMinutes(tz, listOf(desk))
        assertEquals("7", rows("minutes").single()["intensity"])
        store.putMinutes(tz, listOf(walk, desk.copy(heartRate = 60)))
        assertEquals("7", rows("minutes").single()["intensity"])
    }

    @Test
    fun `the light of a minute is that of the band on the wrist, whichever is read first`() {
        fun minute(light: Int?, movement: Int?, steps: Int = 0, pulse: Int? = null) =
            MinuteSample(at(10), steps = steps, heartRate = pulse, light = light, bodyMomentum = movement)
        class Case(val what: String, val worn: MinuteSample, val other: MinuteSample, val light: Int?, val movement: Int?)
        val cases = listOf(
            Case("a walk under a sleeve, the other one on the window sill", minute(0, 1_800, steps = 60, pulse = 96), minute(900, 0), 0, 1_800),
            Case("a ride without a pulse, the other one on the window sill", minute(40, 1_800), minute(900, 0), 40, 1_800),
            Case("asleep and still, the other one under a lamp", minute(0, 0, pulse = 52), minute(300, 0), 0, 0),
            Case("asleep and still while the other one is carried away", minute(0, 0, pulse = 52), minute(300, 2_400), 0, 0),
            Case("the other one doesn't measure either", minute(250, 700), minute(0, 0), 250, 700),
            Case("still, and the other one doesn't measure", minute(250, 0), minute(0, 0), 250, 0),
            Case("the other one says nothing of them", minute(250, 700), minute(null, null, steps = 5, pulse = 80), 250, 700),
            Case("two on the same wrist", minute(240, 760, steps = 20), minute(250, 700, steps = 20), 240, 760),
        )
        for (case in cases) for (order in listOf(case.worn, case.other).orders()) {
            order.forEach { store.putMinutes(tz, listOf(it)) }
            val row = rows("minutes").single()
            assertEquals("${case.what}: $order", listOf(case.light, case.movement).map { it?.toString() }, listOf(row["light"], row["body_momentum"]))
            startAgain()
        }
    }

    @Test
    fun `only a band that measured light or movement is told of`() {
        val told = mutableListOf<Int>()
        ingest = HealthIngest(store) { told += it }
        Band(1).walks(8, 10, BandMinute(steps = 80, heartRate = 100)).read()
        assertEquals(emptyList<Int>(), told)
        Band(2).walks(9, 10, BandMinute(heartRate = 100, light = 3)).read()
        Band(3).walks(10, 10, BandMinute(heartRate = 100, movement = 3)).read()
        assertEquals(listOf(2, 3), told)
    }

    @Test
    fun `the light and the movement of a minute outlive the file they came in`() {
        val worn = Band(1).walks(9, 50)
        val desk = Band(2).lies(0, 24, picked = 11)
        worn.read()
        desk.read()
        fun kept() = rows("minutes").map { listOf(it["ts"], it["light"], it["body_momentum"]) }
        val before = kept()
        assertEquals("the walk, under a sleeve", List(50) { listOf("${at(9, it)}", "40", "3100") }, before.filter { it[0]!!.toLong() in at(9) until at(9, 50) })
        for (band in 1..2) {
            store.writableDatabase.execSQL("DELETE FROM raw_files WHERE band = $band AND detail = 0")
            store.rebuild(ingest::ingest)
            assertEquals("without the minutes of band $band", before, kept())
        }
    }

    // --- nights ---

    private fun file(band: Int, sleeps: List<BandSleep>, pulse: Int, breaths: Double): ActivityFile {
        // Turning over every half an hour.
        val moves = (sleeps.first().start + 1_800 until sleeps.last().end step 1_800).map { it until it + 20 }
        return BandFiles.sleep(sleeps, pulse, BandMotion(moves)) { breaths }.let { ActivityFile(it.id, it.raw, band) }
    }

    /** What the pages tell of the nights: each with its pulse, how it was slept, its movement and its breathing. */
    private fun nights() = store.sleeps(0, Long.MAX_VALUE).map { night ->
        listOf(night.start, night.end, night.avgHr, night.deepMin, store.stages(night), store.motion(night.start, night.end), store.breathing(night.start, night.end))
    }

    @Test
    fun `a night that a band made up on the desk takes nothing from the one slept, whichever comes first`() {
        val whole = listOf(BandSleep(at(-1), listOf(1 to 120, 2 to 90, 3 to 60, 0 to 10, 1 to 140)))
        val parts = listOf(BandSleep(at(-1), listOf(1 to 120, 2 to 60)), BandSleep(at(3), listOf(1 to 100, 3 to 80)))
        val madeUp = listOf(
            "as long" to BandSleep(at(-1, 10), listOf(2 to 430)),
            "twice as long" to BandSleep(at(-5), listOf(1 to 900)),
            "a piece" to BandSleep(at(4), listOf(1 to 90)),
        )
        for (night in listOf(whole, parts)) {
            val slept = file(1, night, pulse = 52, breaths = 13.0)
            startAgain()
            read(listOf(slept))
            val alone = nights()
            assertEquals(night.map { listOf<Any?>(it.start, it.end, 52) }, alone.map { it.take(3) }.asReversed())
            assertEquals(night.size, store.breathing(0, Long.MAX_VALUE).size)
            for ((length, made) in madeUp) for (order in listOf(slept, file(2, listOf(made), pulse = 0, breaths = 9.0)).orders()) {
                val what = "${night.size} slept, one made up $length, read as ${order.map { it.band }}"
                startAgain()
                read(order)
                assertEquals(what, alone, nights())
                store.rebuild(ingest::ingest)
                assertEquals("$what, and read again", alone, nights())
            }
        }
    }

    @Test
    fun `a night that only a band without a pulse has is shown`() {
        read(listOf(file(2, listOf(BandSleep(at(-1), listOf(1 to 420))), pulse = 0, breaths = 13.0)))
        assertEquals(listOf(at(-1), at(6), null), nights().single().take(3))
    }

    @Test
    fun `of two records of one night the one that came last stays, also when the files are read again`() {
        val first = listOf(BandSleep(at(-1), listOf(1 to 200, 2 to 100, 1 to 120)))
        val later = listOf(BandSleep(at(-1, 20), listOf(1 to 180, 2 to 90, 1 to 140)))
        for (other in 1..2) for (order in listOf(file(1, first, pulse = 52, breaths = 13.0), file(other, later, pulse = 55, breaths = 14.0)).orders()) {
            startAgain()
            order.forEach {
                read(listOf(it))
                Thread.sleep(2) // No two files come in the same thousandth of a second.
            }
            val alone = nights()
            val what = "from the bands ${order.map { it.band }}, the first begun at ${order.first().id.timestamp}"
            assertEquals(what, order.last().id.timestamp, alone.single().first())
            store.rebuild(ingest::ingest)
            assertEquals("$what, and read again", alone, nights())
        }
    }

    private fun read(files: List<ActivityFile>) = files.forEach {
        store.putRaw(it)
        ingest.ingest(it)
    }

    // --- the files, and reading them again ---

    @Test
    fun `files that two bands made in the same second are kept apart`() {
        val worn = Band(1).walks(0, 30)
        val desk = Band(2).lies(0, 1)
        worn.read()
        desk.read()
        val files = store.rawFiles().toList()
        assertEquals(listOf(1, 2, 1, 2), files.map { it.band })
        assertEquals("the ids are the same", 2, files.distinctBy { it.id }.size)
        assertEquals("both go to Health Connect", 4, store.pendingHealthExportCount())
        files.forEach { assertNotNull(it.key, store.receivedAt(it.id, it.band)) }
        assertNull(store.receivedAt(files.first().id, 3))
        store.acknowledgeHealthExport(store.pendingHealthExport().sequence)
        assertEquals("only minutes expire", 2, store.deleteSpentRawFiles(midnight + 400 * 86_400L))
        assertDay(2_400, 120, 1_800)
    }

    @Test
    fun `reading the files again changes nothing, also with one of them gone`() {
        val worn = Band(1).walks(9, 50).apply { resting = 52 }
        val desk = Band(2).lies(0, 12, picked = 11)
        worn.read()
        desk.read()
        worn.startsOver().walks(15, 25).read()
        Band(3).walks(18, 25, BandMinute(90, 5, 70, heartRate = 140)).read()
        store.importBatch { it.day(midnight, tz, List(12) { null } + 0b11) }
        val tables = listOf("summaries", "band_summaries", "minutes", "bands")
        val before = tables.associateWith(::rows)
        assertDay(4_000 + 2_000 + 2_250 + 12, 200 + 100 + 125, 3_000 + 1_500 + 1_750)
        repeat(2) {
            store.rebuild(ingest::ingest)
            tables.forEach { assertEquals(it, before[it], rows(it)) }
        }
        for (band in 1..3) {
            store.writableDatabase.execSQL("DELETE FROM raw_files WHERE band = $band AND detail = 1")
            store.rebuild(ingest::ingest)
            tables.forEach { assertEquals("$it without the summary of band $band", before[it], rows(it)) }
        }
    }

    @Test
    fun `a day that only an import had filled in goes to the band whose file is read at last`() {
        store.importBatch { it.day(midnight, tz, listOf(5_000, 250) + List(11) { null }) }
        val walk = BandMinute(steps = 80, kcal = 4, meters = 60, heartRate = 110)
        val file = BandFiles.summary(day, (0 until 100).associate { at(10, it) to walk }, 0, 0)
        store.putRaw(ActivityFile(file.id, file.raw, 2))
        store.rebuild(ingest::ingest)
        assertEquals(listOf(8_000, 400), shown().run { listOf(steps, activeKcal) })
        Band(2).walks(10, 100).walks(20, 5).read()
        assertDay(8_400, 420, 6_300)
        assertEquals("nobody else saw the day", emptyList<Any>(), rows("band_summaries"))
    }

    // --- which band is which ---

    @Test
    fun `each band has its number for good, the first one 1`() {
        assertEquals(listOf(1, 2, 1, 3, 2), listOf("A", "B", "A", "C", "B").map { store.bandNumber("AA:BB:CC:DD:EE:0$it") })
        store.rebuild { }
        assertEquals(listOf(3, 1), listOf("C", "A").map { store.bandNumber("AA:BB:CC:DD:EE:0$it") })
    }

    @Test
    fun `a band gets its number also while something empties the tables`() {
        val emptying = thread { repeat(3_000) { store.writableDatabase.delete("bands", null, null) } }
        while (emptying.isAlive) assertEquals(1, store.bandNumber("AA:BB:CC:DD:EE:01"))
    }

    /** Closes the database and opens it again as an update from schema 12 finds it. */
    private fun updateFrom12() {
        val path = store.writableDatabase.path
        store.close()
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { it.before13(); it.version = 12 }
        store = HealthStore(RuntimeEnvironment.getApplication())
        ingest = HealthIngest(store)
    }

    @Test
    fun `an update keeps what is stored as the first band's, and a second one adds to it`() {
        val worn = Band(1).walks(10, 100)
        worn.read()
        val before = listOf("summaries", "raw_files", "minutes").associateWith(::rows)

        updateFrom12()

        before.forEach { (table, rows) -> assertEquals(table, rows, rows(table)) }
        assertEquals("the one that is paired asks first", 1, store.bandNumber("AA:BB:CC:DD:EE:01"))
        assertEquals(2, store.bandNumber("AA:BB:CC:DD:EE:02"))
        Band(2).lies(picked = 15).read()
        assertDay(8_012, 400, 6_000)
        worn.walks(20, 5).read()
        assertDay(8_412, 420, 6_300)
    }

    @Test
    fun `a day from before the counters were kept is the first band's whole count`() {
        fun before() {
            Band(1).walks(10, 100).read()
            store.writableDatabase.execSQL("UPDATE summaries SET steps_offset = NULL, steps_band = NULL, kcal_offset = NULL, kcal_band = NULL")
        }
        before()
        store.writableDatabase.execSQL("DELETE FROM minutes")
        Band(2).lies(picked = 15).read()
        assertEquals(listOf(8_000, 400), shown().run { listOf(steps, activeKcal) })
        startAgain()
        // What it burned adds to the next one's, also where the minutes, which are rough, say less.
        before()
        store.writableDatabase.execSQL("UPDATE minutes SET active_kcal = 2 WHERE active_kcal > 0")
        Band(2).walks(15, 125).read()
        assertDay(18_000, 900, 13_500)
    }

    // --- days that an earlier version left with the zeros of another band ---

    /** The day as the version before left it: it took both bands for one, and the last minutes read for the only ones. */
    private fun asBefore(worn: Band, desk: Band) {
        worn.read()
        desk.read()
        store.writableDatabase.execSQL("UPDATE minutes SET steps = 0, distance = 0, active_kcal = 0, intensity = 7 WHERE ts != ${at(15)}")
    }

    @Test
    fun `a day that lost its count to a band on the desk gets it back`() {
        // A ride has calories and distance, and not one step.
        val ride = BandMinute(kcal = 8, meters = 300, heartRate = 130)
        asBefore(Band(1).walks(10, 100).walks(17, 30, ride), Band(1).lies(picked = 15))
        assertDay(12, 0, 0, "as the page said")
        store.acknowledgeHealthExport(store.pendingHealthExport().sequence)
        store.writableDatabase.execSQL("DELETE FROM minutes WHERE ts = ${at(10, 7)}")
        val rest = rows("minutes").size

        assertEquals("one is gone, and stays so", 99 + 30, store.recoverMinutes())

        assertEquals(rest, rows("minutes").size)
        assertEquals(listOf("80", "4", "60", "110"), rows("minutes").single { it["ts"] == "${at(10)}" }.let { m -> listOf("steps", "active_kcal", "distance", "hr").map { m[it] } })
        assertDay(8_012, 400 + 240, 5_940 + 9_000)
        assertEquals("only the file that had more goes out again", listOf(at(10)), store.pendingHealthExport().fileTimes)
        store.acknowledgeHealthExport(store.pendingHealthExport().sequence)
        assertEquals("again finds nothing", 0, store.recoverMinutes())
        assertEquals(0, store.pendingHealthExportCount())
    }

    @Test
    fun `looking for lost counts leaves a day that lost none as it was`() {
        Band(1).walks(10, 100).lies(11, 12).read()
        store.importBatch { it.minute(at(10), tz, 200, null, null, 60, 90, 33) }
        val before = rows("minutes")
        assertEquals(0, store.recoverMinutes())
        assertEquals(before, rows("minutes"))
    }

    // --- days drawn at random ---

    /**
     * Two or three bands over a day, each worn, on the desk or away in each of its hours, read in any order and as often as chance has it, and
     * starting over now and then. In the end the day must have the most that any of them saw in each minute. All of them count one calorie for
     * 20 steps here, so the calories are known too, except for a band that started over so early that its new count hides the old one.
     */
    @Test
    fun `any day of several bands has the larger count of each minute`() {
        for (seed in 1..DAYS) {
            val random = Random(seed)
            val bands = List(random.nextInt(2, 4)) { Band(it + 1) }
            /** What the phone was told of each minute: the most that any band saw. */
            val best = TreeMap<Long, Int>()
            val unread = bands.associateWith { TreeMap<Long, Int>() }
            fun read(band: Band) {
                band.read()
                unread.getValue(band).run { forEach { (minute, steps) -> best.merge(minute, steps, ::maxOf) }; clear() }
            }
            val story = StringBuilder("seed $seed:")
            var startedOver = false
            for (hour in 6 until 22) {
                // Now and then two on the same wrist.
                val worn = bands.filter { random.nextInt(bands.size) == 0 }
                val walk = random.nextInt(5, 40)
                for (band in bands) when {
                    band in worn -> {
                        val steps = random.nextInt(2, 7) * 20
                        band.walks(hour, walk, BandMinute(steps, steps / 20, steps * 3 / 4, heartRate = random.nextInt(80, 150)))
                        repeat(walk) { unread.getValue(band)[at(hour, it)] = steps }
                        story.append(" $hour h band ${band.number} walks $walk x $steps;")
                    }
                    random.nextBoolean() -> band.lies(hour, hour + 1).also { for (m in 0 until 60) unread.getValue(band)[at(hour, m)] = 0 }
                }
                if (random.nextInt(4) == 0) bands.random(random).let { story.append(" read ${it.number};"); read(it) }
                if (random.nextInt(25) == 0) bands.random(random).let { story.append(" ${it.number} starts over;"); read(it); it.startsOver(); startedOver = true }
            }
            bands.shuffled(random).forEach(::read)
            val steps = best.values.sum()
            assertEquals("$story", steps, shown().steps)
            if (!startedOver) assertEquals("$story", steps / 20, shown().activeKcal)
            else assertTrue("$story ${shown().activeKcal} of ${steps / 20} kcal", shown().activeKcal!! in steps / 30..steps / 20)
            startAgain()
        }
    }

    private companion object {
        const val DAYS = 60
    }
}

/** Takes away what schema 13 and the later ones added, as in a database that an earlier version wrote. */
internal fun SQLiteDatabase.before13() {
    before14()
    listOf("bands", "band_summaries").forEach { execSQL("DROP TABLE $it") }
    listOf("raw_files", "summaries").forEach { without(it, setOf("band")) }
}

/** Leaves [table] as it was before a later version added [columns], rows and all. */
internal fun SQLiteDatabase.without(table: String, columns: Set<String>) {
    val kept = rawQuery("PRAGMA table_info($table)", null).use { c ->
        buildList {
            while (c.moveToNext()) {
                val key = if (c.getInt(5) > 0 && table != "manual") " PRIMARY KEY" else ""
                val required = if (c.getInt(3) > 0) " NOT NULL" else ""
                add(c.getString(1) to c.getString(2) + key + required + (c.getString(4)?.let { " DEFAULT $it" } ?: ""))
            }
        }
    }.filter { it.first !in columns }
    execSQL("ALTER TABLE $table RENAME TO newer")
    val key = if (table == "manual") ", PRIMARY KEY (ts, kind)" else ""
    execSQL("CREATE TABLE $table (${kept.joinToString { "${it.first} ${it.second}" }}$key)")
    execSQL("INSERT INTO $table SELECT ${kept.joinToString { it.first }} FROM newer")
    execSQL("DROP TABLE newer")
}
