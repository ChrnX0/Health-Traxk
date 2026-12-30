package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.content.Context
import club.touchtech.openmemeband.protocol.activity.AlertReading
import club.touchtech.openmemeband.protocol.activity.BandAlert
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.protocol.features.UsageRecord.Line
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.airsense.AirSenseSettings
import club.touchtech.openmemeband.protocol.airsense.MaskKind
import club.touchtech.openmemeband.protocol.airsense.TherapyMode
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapDetail
import club.touchtech.openmemeband.protocol.cpap.CpapMinute
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.protocol.cpap.Spread
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.protocol.fit.TrackFiles
import club.touchtech.openmemeband.protocol.sound.HeardMinute
import club.touchtech.openmemeband.protocol.sound.HeardSound
import club.touchtech.openmemeband.protocol.sound.NoiseSource
import club.touchtech.openmemeband.protocol.sound.SoundKind
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.zip.ZipFile
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What goes out when someone exports their own data. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthDataExportTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore

    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun open() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        context.deleteDatabase("health.db")
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    private fun csv(): Map<String, List<String>> {
        val zip = File(folder.root, "health.zip").also { HealthDataExport.writeCsv(store, it) }
        return ZipFile(zip).use { z ->
            z.entries().asSequence().associate { e ->
                e.name.removeSuffix(".csv") to z.getInputStream(e).bufferedReader().readText().split("\r\n").dropLast(1)
            }
        }
    }

    private fun json(counted: Map<LocalDate, Counted> = emptyMap()): JSONObject {
        val zip = File(folder.root, "health-json.zip").also { HealthDataExport.writeJson(store, it, counted) }
        val text = ZipFile(zip).use { it.getInputStream(it.getEntry("health-traxk-health.json")).bufferedReader().readText() }
        return JSONObject(text).getJSONObject("tables")
    }

    /** The days as the spreadsheet has them, each by the name of its column. */
    private fun days(counted: Map<LocalDate, Counted> = emptyMap()): List<Map<String, String>> {
        val zip = File(folder.root, "days.zip").also { HealthDataExport.writeCsv(store, it, counted) }
        val lines = ZipFile(zip).use { it.getInputStream(it.getEntry("days_as_shown.csv")).bufferedReader().readText().split("\r\n").dropLast(1).map { l -> l.split(",") } }
        return lines.drop(1).map { lines.first().zip(it).toMap() }
    }

    private val zone get() = ZoneId.systemDefault()
    private val today get() = LocalDate.now(zone)

    /** [hour] of the day [back] days ago. */
    private fun at(back: Long, hour: String) = today.minusDays(back).atTime(LocalTime.parse(hour)).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    /** Two hours of walking from [hour], [steps] in all. */
    private fun walk(back: Long, hour: String, steps: Int) =
        at(back, hour).let { from -> store.putMinutes(offset(from), List(120) { MinuteSample(from + it * 60L, steps = steps / 120, distanceM = 50, heartRate = 100) }) }

    private fun sleep(start: Long, end: Long, deep: Int, light: Int, nap: Boolean = false) = store.putSleep(
        HealthStore.Sleep(start, end, offset(start), deep, light, 0, 0, null, null, null, nap),
        listOf(HealthStore.Stage(start, start + deep * 60L, SleepStage.DEEP), HealthStore.Stage(start + deep * 60L, end, SleepStage.LIGHT)), "sleep$start",
    )

    private fun summary(back: Long, vararg values: Pair<String, Int>) = store.writableDatabase.insertOrThrow("summaries", null, ContentValues().apply {
        val midnight = at(back, "00:00")
        put("ts", midnight)
        put("tz", offset(midnight))
        values.forEach { (column, value) -> put(column, value) }
    })

    @Test
    fun `no table of the person's data is left out`() {
        assertEquals(HealthStore.EXPORT_TABLES + "days_as_shown", csv().keys)
        assertEquals(HealthStore.EXPORT_TABLES + "days_as_shown", json().keys().asSequence().toSet())
    }

    @Test
    fun `the CPAP's nights go out by their evening, and its events by their hour, when they have one`() {
        val pause = at(0, "01:00")
        store.putCpap(
            listOf(
                CpapNight(
                    today.minusDays(1), usageMinutes = 412, ahi = 1.3, leak = 4.8,
                    breathing = listOf(BreathingEvent("hypopnea", pause, pause + 12, 12), BreathingEvent("rera", null, null, null)),
                    machine = listOf(MachineEvent("maskOn", pause - 3_600)),
                ),
            ),
        )
        val zip = File(folder.root, "cpap.zip").also { HealthDataExport.writeCsv(store, it) }
        fun sheet(name: String) = ZipFile(zip).use { it.getInputStream(it.getEntry("$name.csv")).bufferedReader().readText() }.split("\r\n").dropLast(1).map { it.split(",") }
            .let { lines -> lines.drop(1).map { lines.first().zip(it).toMap() } }
        val evening = today.minusDays(1)
        val night = sheet("cpap_nights").single()
        assertEquals(listOf("$evening", "412", "1.3", "4.8", ""), listOf("local_time", "usage_min", "ahi", "leak", "score").map { night[it] })
        val events = sheet("cpap_events")
        assertEquals(listOf("hypopnea", "rera", "maskOn"), events.map { it["kind"] })
        assertEquals(listOf("01:00", "", "00:00"), events.map { it["local_time"]!!.drop(11).take(5) })
        assertEquals(List(3) { "$evening" }, events.map { it["evening_date"] })
        val same = json().getJSONArray("cpap_events").let { a -> List(a.length()) { a.getJSONObject(it) } }
        assertEquals(listOf(false, true, false), same.map { it.isNull("local_time") })
        assertEquals("$evening", json().getJSONArray("cpap_nights").getJSONObject(0).getString("local_time"))
    }

    @Test
    fun `what the phone heard goes out in words and counts, with why it stopped`() {
        val bed = at(1, "23:00")
        val sounds = listOf(
            HeardSound(SoundKind.SNORE, 0, 4, 12), HeardSound(SoundKind.SNORE, 12, 4, 12), HeardSound(SoundKind.SNORE, 24, 4, 12), HeardSound(SoundKind.COUGH, 60, 2, 30),
            HeardSound(SoundKind.NOISE, 80, 3, 20, NoiseSource.DOG), HeardSound(SoundKind.NOISE, 90, 3, 20, NoiseSource.DOG), HeardSound(SoundKind.NOISE, 99, 3, 20, NoiseSource.RAIN),
            HeardSound(SoundKind.NOISE, 120, 3, 20),
        )
        store.putHeard(bed, offset(bed), 1, listOf(HeardMinute(bed, -70, 240, sounds), HeardMinute(bed + 60, null, 0, emptyList())))
        store.endListening(bed, ListeningEnd.UP)
        val told = csv()
        fun sheet(name: String) = told.getValue(name).map { it.split(",") }.let { lines -> lines.drop(1).map { lines.first().zip(it).toMap() } }
        val night = sheet("sound_nights").single()
        assertEquals(listOf("up", "60", "9", "1"), listOf("ended_name", "heard", "snored", "coughs").map { night[it] })
        assertEquals("${today.minusDays(1)} 23:00", night["local_time"]!!.replace('T', ' ').take(16))
        val (first, second) = sheet("sound_minutes")
        assertEquals(listOf("3", "1", "0", "4", "dog rain"), listOf("snores", "coughs", "voices", "noises", "noise_names").map { first[it] })
        assertEquals(listOf("0", "0", "0", "0", ""), listOf("snores", "coughs", "voices", "noises", "noise_names").map { second[it] })
        assertEquals("up", json().getJSONArray("sound_nights").getJSONObject(0).getString("ended_name"))
    }

    @Test
    fun `what only the CPAP itself tells goes out by its evening, each minute and each change of its settings by their hour`() {
        val evening = today.minusDays(1)
        val on = at(0, "01:00")
        store.putCpapRead(
            listOf(
                CpapRead(
                    CpapNight(evening, usageMinutes = 412), CpapDetail(central = 0.1, leak = Spread(1.2, 8.4, 30.0)), readTo = on + 412 * 60,
                    minutes = listOf(CpapMinute(on, 6.2, 4.0, 1.2, 14.25, 7.2), CpapMinute(on + 60, 6.6, null, null, 13.5, null)), ahead = 95,
                ),
            ),
        )
        store.putCpapSettings(listOf(AirSenseSettings(on, TherapyMode.AUTOSET, 6.0, 14.0, 4.0, 2.0, false, null, true, MaskKind.FULL_FACE, true, 4, 27.0)))
        val sheets = csv().mapValues { (_, lines) -> lines.map { it.split(",") }.let { rows -> rows.drop(1).map { rows.first().zip(it).toMap() } } }
        fun row(table: String, row: Int, vararg columns: String) = columns.map { sheets.getValue(table)[row][it] }
        assertEquals(listOf("$evening", "95", "0.1", "", "1.2", "8.4", "30.0"), row("cpap_days", 0, "local_time", "ahead", "central", "obstructive", "leak_median", "leak_95", "leak_max"))
        assertEquals(listOf("01:00", "01:01"), sheets.getValue("cpap_minutes").map { it["local_time"]!!.drop(11).take(5) })
        assertEquals(listOf("$evening", "6.6", "", "", "13.5", ""), row("cpap_minutes", 1, "evening_date", "pressure", "expiratory", "leak", "breaths", "ventilation"))
        assertEquals(listOf("AUTOSET", "6.0", "14.0", "1", "", "FULL_FACE"), row("cpap_settings", 0, "mode", "least", "greatest", "ramp_by_itself", "ramp", "mask"))
        assertEquals("01:00", sheets.getValue("cpap_settings").single()["local_time"]!!.drop(11).take(5))
    }

    @Test
    fun `what the person's own scale and monitor measured goes out with all that they said`() {
        fun clock(hour: String) = today.minusDays(1).atTime(LocalTime.parse(hour))
        store.putOmron(
            listOf(
                OmronRecord(0, byteArrayOf(1, -1), BodyReading(clock("07:05"), 80.05, 28.1, null, 11, 1717, 27.0, number = 7)),
                OmronRecord(1, byteArrayOf(2, -2), BodyReading(clock("07:06"), 80.0, 28.2, 31.9, 11, 1716, 27.0, number = 8)),
                OmronRecord(0, byteArrayOf(3, -3), PressureReading(clock("07:08:09"), 121, 78, 61, moved = true, irregular = false, cuffWell = true, wristWell = true)),
            ),
            OmronOwner("5f1c09aa", 1),
            zone,
        )
        val sheets = csv().mapValues { (_, lines) -> lines.map { it.split(",") }.let { rows -> rows.drop(1).map { rows.first().zip(it).toMap() } } }
        fun row(sheet: String, i: Int, vararg columns: String) = sheets.getValue(sheet)[i].let { row -> columns.map { row[it] } }
        assertEquals(
            listOf("07:05", "80.05", "28.1", "", "11", "1717", "27.0", "7", "5f1c09aa", "2", "01ff"),
            row("body_readings", 0, "local_time", "kg", "fat", "muscle", "visceral", "bmr", "bmi", "number", "device", "person", "raw")
                .mapIndexed { i, it -> if (i == 0) it!!.drop(11).take(5) else it },
        )
        assertEquals(listOf("80.0", "8"), row("body_readings", 1, "kg", "number"))
        assertEquals(
            listOf("07:08:09", "121", "78", "61", "1", "0", "1", "1", "03fd"),
            row("pressure_readings", 0, "local_time", "systolic", "diastolic", "pulse", "moved", "irregular", "cuff_well", "wrist_well", "raw")
                .mapIndexed { i, it -> if (i == 0) it!!.drop(11).take(8) else it },
        )
        assertEquals(80.05, json().getJSONArray("body_readings").getJSONObject(0).getDouble("kg"), 0.0)
    }

    @Test
    fun `each day goes out as its page shows it, also one the band never summed up`() {
        walk(3, "10:00", 6_000)
        summary(1, "steps" to 7_000, "resting_hr" to 57, "avg_hr" to 71)
        walk(1, "10:00", 2_400)
        val days = days()
        // Two days ago nothing was recorded, and today nothing was yet.
        assertEquals(listOf(today.minusDays(3).toString(), today.minusDays(1).toString()), days.map { it["date"] })
        assertEquals(listOf("6000", "7000"), days.map { it["steps"] })
        assertEquals(listOf("6000", "6000"), days.map { it["distance_m"] })
        assertEquals(listOf("", "57"), days.map { it["resting_hr"] })
        assertEquals(listOf("100", "71"), days.map { it["avg_hr"] })
        assertEquals(listOf("", ""), days.map { it["asleep_min"] })
    }

    @Test
    fun `today goes out with what the band has counted since the last sync`() {
        summary(0, "steps" to 3_000, "standing_mask" to 0b111)
        val counted = mapOf(today to Counted(today, at(0, "12:00"), RealtimeStats(steps = 4_321, calories = 90, heartRate = null, standingHours = 5)))
        val day = days(counted).single()
        assertEquals("4321" to "5", day["steps"] to day["standing_hours"])
        val same = json(counted).getJSONArray("days_as_shown").getJSONObject(0)
        assertEquals(4_321 to 5, same.getInt("steps") to same.getInt("standing_hours"))
        assertTrue(same.isNull("resting_hr"))
        // The band's own total stays as it was recorded.
        assertEquals(3_000, json(counted).getJSONArray("summaries").getJSONObject(0).getInt("steps"))
    }

    @Test
    fun `a night slept in two stretches is one night, and the nap is apart`() {
        sleep(at(1, "23:00"), at(0, "02:00"), deep = 60, light = 120)
        sleep(at(0, "03:00"), at(0, "06:30"), deep = 30, light = 180)
        sleep(at(0, "13:00"), at(0, "13:40"), deep = 0, light = 40, nap = true)
        val day = days().single()
        assertEquals(listOf("390", "90", "300", "60", "40"), listOf("asleep_min", "deep_min", "light_min", "awake_min", "nap_min").map { day[it] })
        assertEquals("23:00" to "06:30", day["sleep_start"]!!.substring(11, 16) to day["sleep_end"]!!.substring(11, 16))
        val night = store.sleeps(0, Long.MAX_VALUE).byDay(zone).single().whole { store.stages(it) }
        assertEquals("${SleepScores.of(store, night.session, night.stages)!!.value}", day["sleep_score"])
    }

    @Test
    fun `a sleep goes out as recorded, with what the user made of it beside it`() {
        val nights = listOf(3L, 2L, 1L, 0L).map { back -> at(back + 1, "23:00") to at(back, "07:00") }
        nights.forEach { (start, end) -> sleep(start, end, deep = 80, light = 400) }
        SleepAdjustmentsStore.save(context, nights[1].first, nights[1].second, nights[1].first + 3_600, nights[1].second - 1_800)
        SleepMarksStore.set(context, nights[2].first, nights[2].second, SleepMarks.Kind.HIDDEN)
        SleepMarksStore.set(context, nights[3].first, nights[3].second, SleepMarks.Kind.NAP)
        val rows = json().getJSONArray("sleep").let { a -> List(a.length()) { a.getJSONObject(it) } }
        assertEquals(nights, rows.map { it.getLong("start") to it.getLong("end_ts") })
        assertEquals(List(4) { 400 }, rows.map { it.getInt("light_min") })
        assertEquals(listOf(null, nights[1].first + 3_600, null, null), rows.map { r -> "corrected_start".takeUnless(r::isNull)?.let(r::getLong) })
        assertEquals(listOf(null, nights[1].second - 1_800, null, null), rows.map { r -> "corrected_end".takeUnless(r::isNull)?.let(r::getLong) })
        assertEquals(listOf(null, null, "hidden", "nap"), rows.map { r -> "corrected_kind".takeUnless(r::isNull)?.let(r::getString) })
        // The day of the hidden one has no night, and that of the nap has the nap alone.
        assertEquals(listOf("480" to "", "390" to "", "" to "480"), days().map { it["asleep_min"] to it["nap_min"] })
    }

    @Test
    fun `the files of a workout have the pulse of the day where it brought none, and its own readings stay`() {
        val start = at(1, "10:00")
        walk(1, "10:00", 6_000)
        fun workout(end: Long, vararg more: Pair<String, Number>) = store.writableDatabase.insertOrThrow("workouts", null, ContentValues().apply {
            (listOf("start" to start, "end_ts" to end, "tz" to offset(start), "sport" to 1, "file_subtype" to 1) + more).forEach { (k, v) -> put(k, v.toLong()) }
        })
        workout(start + 600)
        // Every half minute how fast it went, and never a pulse.
        store.putSamples(start, List(20) { HealthStore.Sample(start + it * 30L, null, 2.5, 160) })
        val w = store.workout(start)!!
        val readings = store.readings(w)
        assertTrue(readings.byTheMinute)
        assertEquals(List(11) { start + it * 60L to 100 }, readings.pulse)
        assertEquals("one reading for each moment", readings.samples.map { it.time }.distinct(), readings.samples.map { it.time })
        val told = w.withPulse(readings.pulse)
        assertEquals(100 to 100, told.avgHr to told.maxHr)
        val read = TrackFiles.parse(RouteExport.fit(told, emptyList(), readings.samples)).single()
        assertEquals("the pace of every half minute, and the pulse beside it", List(20) { 2.5 }, read.points.filter { it.time < start + 600 }.map { it.speedMs })
        assertEquals(List(21) { 100 }, read.points.map { it.heartRate })
        // One that brought its own keeps it.
        store.putSamples(start, List(20) { HealthStore.Sample(start + it * 30L, 140, 2.5, 160) })
        assertFalse(store.readings(w).byTheMinute)
        assertEquals(setOf(140), store.readings(w).pulse.map { it.second }.toSet())
    }

    @Test
    fun `a workout that came with half of its pulse keeps that half, and only the other is of its minutes`() {
        val start = at(1, "10:00")
        walk(1, "10:00", 6_000)
        fun told(vararg own: Pair<String, Number>): Pair<Int?, Int?> {
            store.writableDatabase.delete("workouts", null, null)
            store.writableDatabase.insertOrThrow("workouts", null, ContentValues().apply {
                (listOf("start" to start, "end_ts" to start + 600, "tz" to offset(start), "sport" to 1, "file_subtype" to 1) + own).forEach { (k, v) -> put(k, v.toLong()) }
            })
            return store.told(store.workout(start)!!).let { it.avgHr to it.maxHr }
        }
        assertEquals(100 to 100, told())
        assertEquals("what is stored stays as it came", null to null, store.workout(start)!!.let { it.avgHr to it.maxHr })
        assertEquals(97 to 100, told("avg_hr" to 97))
        assertEquals(100 to 131, told("max_hr" to 131))
        assertEquals(97 to 131, told("avg_hr" to 97, "max_hr" to 131))
    }

    @Test
    fun `what the band noticed goes out record by record and by time, each kind by its name`() {
        val at = 1_797_786_125L
        store.putAlerts(
            listOf(
                BandAlert(BandAlertKind.IRREGULAR_RHYTHM, at + 3_600, at + 4_500, null, emptyList()),
                BandAlert(BandAlertKind.HIGH_HEART_RATE, at + 7_200, at + 7_260, 100, listOf(AlertReading(at + 7_200, 101))),
                BandAlert(BandAlertKind.HIGH_HEART_RATE, at, at + 660, 100, listOf(AlertReading(at, 104), AlertReading(at + 60, 118))),
            ),
            tz = -10_800, band = 2,
        )
        assertEquals(
            listOf(
                "local_time,band,kind,start,end_ts,tz,threshold,lowest,highest,readings,kind_name",
                "2026-12-20T14:02:05-03:00,2,0,1797786125,1797786785,-10800,100,104,118,2,high_heart_rate",
                "2026-12-20T15:02:05-03:00,2,4,1797789725,1797790625,-10800,,,,0,irregular_rhythm",
                "2026-12-20T16:02:05-03:00,2,0,1797793325,1797793385,-10800,100,101,101,1,high_heart_rate",
            ),
            csv().getValue("band_alerts"),
        )
    }

    @Test
    fun `what the band noted about its use goes out as it wrote it, with a word for what is known`() {
        val at = 1_797_786_125L
        store.putUsage(listOf(Line(3, "3", at + 60, 2_880, "20,2,100,4,170,0"), Line(1, "5", at, 4, ""), Line(5, "39", at + 90, 0, "1,0,0,0,0,0")), band = 2)
        assertEquals(
            listOf(
                "local_time,band,at,type,code,seconds,rest,what",
                "2026-12-20T14:02:05-03:00,2,1797786125,1,5,4,,screen_wrist",
                "2026-12-20T14:03:05-03:00,2,1797786185,3,3,2880,\"20,2,100,4,170,0\",charge",
                "2026-12-20T14:03:35-03:00,2,1797786215,5,39,0,\"1,0,0,0,0,0\",",
            ),
            csv().getValue("band_usage"),
        )
    }

    @Test
    fun `a workout's other fields go out with their names, and a number where there is none`() {
        store.putWorkoutFields(1_795_212_600, mapOf(5 to 4_321L, 25 to 3.5f, 28 to 9L))
        assertEquals(
            listOf("workout,field,value,field_name", "1795212600,5,4321,distance_m", "1795212600,25,3.5,aerobic_effect", "1795212600,28,9,"),
            csv().getValue("workout_fields").map { it.substringAfter(',') },
        )
    }
}
