package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.health.SleepDiaryStore.isAtypicalContext
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.TimeInBed
import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.ui.trends.averageSleepClock
import club.touchtech.openmemeband.ui.trends.nightDate
import club.touchtech.openmemeband.ui.trends.sessionText
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One night, one length, wherever it is asked for. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class NightsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val utc: ZoneId = ZoneOffset.UTC

    private fun at(text: String) = LocalDateTime.parse(text).toEpochSecond(ZoneOffset.UTC)

    private fun sleep(from: String, to: String, asleep: Int?, nap: Boolean = false, tz: Int = 0) =
        HealthStore.Sleep(at(from), at(to), tz, asleep?.let { 0 }, asleep, asleep?.let { 0 }, asleep?.let { 0 }, null, null, null, nap)

    /** Eight hours from 23:00, over [back] days before [day], of which [asleep] minutes were slept. */
    private fun night(day: LocalDate, back: Long, asleep: Int?, nap: Boolean = false) =
        day.minusDays(back + 1).atTime(23, 0).let { sleep("$it", "${it.plusHours(8)}", asleep, nap) }

    @Before
    fun empty() {
        context.deleteDatabase("health.db")
        context.getSharedPreferences("sleep_notes", Context.MODE_PRIVATE).edit().clear().commit()
        context.filesDir.resolve("sleep_diary.json").delete()
    }

    @Test
    fun `time in bed is never passed off as sleep`() {
        val day = listOf(sleep("2026-12-21T23:00", "2026-12-22T06:30", null)).byDay(utc).single()
        assertNull(day.sleptMinutes)
        assertEquals(450, day.inBedOnly)
    }

    @Test
    fun `the time in bed begins when they lay down`() {
        val night = sleep("2026-12-21T23:00", "2026-12-22T06:30", null).copy(inBed = at("2026-12-21T22:40"))
        assertEquals(470, listOf(night).byDay(utc).single().inBedOnly)
    }

    @Test
    fun `a night in two stretches is in bed since the first time they lay down`() {
        val first = sleep("2026-12-21T23:00", "2026-12-22T02:00", 170).copy(inBed = at("2026-12-21T22:45"))
        val second = sleep("2026-12-22T02:30", "2026-12-22T07:00", 260).copy(inBed = at("2026-12-22T02:20"))
        assertEquals(at("2026-12-21T22:45"), listOf(first, second).byDay(utc).single().asOne.inBed)
        assertNull("nobody knows when that was", listOf(first.copy(inBed = null), second).byDay(utc).single().asOne.inBed)
    }

    @Test
    fun `lying awake makes no sleep longer`() {
        val evening = sleep("2026-12-21T23:00", "2026-12-22T02:00", null).copy(inBed = at("2026-12-21T20:10"))
        val night = sleep("2026-12-22T05:30", "2026-12-22T09:00", null)
        val day = listOf(evening, night).byDay(utc).single()
        assertEquals(night, day.main)
        assertEquals(180, day.napMinutes)
    }

    @Test
    fun `how the time in bed went is known when the band says when they lay down`() {
        val night = sleep("2026-12-21T23:00", "2026-12-22T06:30", 420).copy(awakeMin = 30, inBed = at("2026-12-21T22:40"))
        assertEquals(TimeInBed(at("2026-12-21T22:40"), night.start, night.end, slept = 420, awake = 30), night.timeInBed)
        assertNull(night.copy(inBed = null).timeInBed)
        assertNull("a nap", night.copy(nap = true).timeInBed)
    }

    @Test
    fun `a night in two stretches is as long as both, and naps stay apart`() {
        val day = listOf(
            sleep("2026-12-21T23:00", "2026-12-22T03:00", 230),
            sleep("2026-12-22T04:00", "2026-12-22T06:30", 140),
            sleep("2026-12-22T14:00", "2026-12-22T14:40", null, nap = true),
        ).byDay(utc).single()
        assertEquals(370, day.sleptMinutes)
        assertEquals(40, day.napMinutes)
        assertEquals(2, day.stretches.size)
    }

    @Test
    fun `the usual bedtime comes from the ordinary nights of the two weeks before`() {
        val day = LocalDate.of(2026, 12, 22)
        val nights = listOf(
            night(day, 0, 100), night(day, 1, 420), night(day, 2, 460), night(day, 3, 500), night(day, 4, 60, nap = true),
            night(day, 5, null), night(day, 6, 100), night(day, 14, 460), night(day, 15, 100),
        ).byDay(utc)
        val before = nights.usualBefore(day, unusual = setOf(day.minusDays(6).toEpochDay()))
        assertEquals(setOf(1L, 2L, 3L, 5L, 14L), before.map { day.toEpochDay() - it.date.toEpochDay() }.toSet())
        assertEquals("a night nobody knows the length of has a start all the same", 5, before.bedtime(DayKind.WORK, WorkCalendar(emptySet()))?.nights)
    }

    @Test
    fun `how long one usually sleeps comes from the ordinary nights of the six weeks before`() {
        val day = LocalDate.of(2026, 12, 22)
        val counted = listOf(1L to 420, 2L to 440, 9L to 460, 16L to 480, 23L to 500, 30L to 520, 42L to 540).map { (back, asleep) -> night(day, back, asleep) }
        val others = listOf(night(day, 0, 100), night(day, 4, 60, nap = true), night(day, 5, null), night(day, 6, 100), night(day, 43, 100))
        val unusual = setOf(day.minusDays(6).toEpochDay())
        val noDaysOff = WorkCalendar(emptySet())
        val usual = (counted + others).byDay(utc).usualSleep(day, unusual, noDaysOff)!!
        assertEquals(7, usual.typical.nights)
        assertEquals(480.0, usual.typical.value, 0.01)
        assertNull("one night less is too few", (counted.drop(1) + others).byDay(utc).usualSleep(day, unusual, noDaysOff))
    }

    @Test
    fun `the time up between two stretches is time awake`() {
        val day = listOf(
            sleep("2026-12-21T23:00", "2026-12-22T03:00", 230),
            sleep("2026-12-22T04:00", "2026-12-22T06:30", 140),
            sleep("2026-12-22T14:00", "2026-12-22T14:40", null, nap = true),
        ).byDay(utc).single()
        val (night, stages) = day.whole { listOf(HealthStore.Stage(it.start, it.end, SleepStage.LIGHT)) }
        assertEquals(at("2026-12-21T23:00") to at("2026-12-22T06:30"), night.start to night.end)
        assertEquals(370, night.recordedSleepMinutes)
        assertEquals(60, night.awakeMin)
        assertEquals(listOf(SleepStage.LIGHT, SleepStage.AWAKE, SleepStage.LIGHT), stages.map { it.stage })
        assertEquals(at("2026-12-22T03:00") to at("2026-12-22T04:00"), stages[1].start to stages[1].end)
    }

    @Test
    fun `an evening on the sofa is not part of the night it came after`() {
        val day = listOf(
            sleep("2026-12-21T23:00", "2026-12-22T06:30", 440),
            sleep("2026-12-22T20:00", "2026-12-22T20:50", 45),
        ).byDay(utc).single()
        assertEquals(440, day.sleptMinutes)
        assertEquals(45, day.napMinutes)
        assertEquals(at("2026-12-22T06:30"), day.last.end)
    }

    @Test
    fun `a broken night is scored whole, and so is the bedtime of the night before`() {
        val zone = ZoneId.systemDefault()
        val away = zone.rules.getOffset(Instant.ofEpochSecond(at("2026-12-21T12:00"))).totalSeconds
        fun here(from: String, to: String, asleep: Int) = sleep(from, to, asleep, tz = away).let { it.copy(start = it.start - away, end = it.end - away) }
        fun stages(s: HealthStore.Sleep) = listOf(HealthStore.Stage(s.start, s.end, SleepStage.LIGHT))
        val store = HealthStore(context)
        val parts = listOf(here("2026-12-20T21:30", "2026-12-20T23:00", 90), here("2026-12-20T23:45", "2026-12-21T06:15", 390))
        val evening = here("2026-12-21T21:30", "2026-12-22T06:15", 525)
        (parts + evening).forEach { store.putSleep(it, stages(it), "file${it.start}") }
        store.putHrv(HealthStore.Hrv(evening.start, evening.end, 0, 50.0, 60, 50), "a")
        store.putHrv(HealthStore.Hrv(parts[1].start, parts[1].end, 0, 50.0, 60, 50), "b")
        val scores = ReadinessCalc.days(store, listOf(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 22)), zone).map { it.sleepScore }
        val unbroken = here("2026-12-20T21:30", "2026-12-21T06:15", 480).copy(awakeMin = 45)
        val up = HealthStore.Stage(parts[0].end, parts[1].start, SleepStage.AWAKE)
        assertEquals(SleepScores.of(unbroken, stages(parts[0]) + up + stages(parts[1]), emptyList())?.value, scores[0])
        assertEquals(SleepScores.of(evening, stages(evening), listOf(unbroken))?.value, scores[1])
        store.close()
    }

    @Test
    fun `the written report has the whole night`() = runBlocking {
        val store = HealthStore(context)
        val night = listOf(sleep("2026-12-21T23:00", "2026-12-22T03:00", 230), sleep("2026-12-22T04:00", "2026-12-22T06:30", 140))
        night.forEach { store.putSleep(it, listOf(HealthStore.Stage(it.start, it.end, SleepStage.LIGHT)), "file${it.start}") }
        val report = JSONObject(SleepReportExport.report(store, store.sleeps(0, at("2026-12-23T00:00")).byDay(utc).single()))
        assertEquals("2026-12-21T23:00Z", report.getString("start"))
        assertEquals("2026-12-22T06:30Z", report.getString("end"))
        assertEquals(370, report.getInt("light_minutes"))
        assertEquals(60, report.getInt("awake_minutes"))
        assertEquals(3, report.getJSONArray("stages").length())
        store.close()
    }

    @Test
    fun `a day with only naps has no night`() {
        val day = listOf(sleep("2026-12-22T14:00", "2026-12-22T14:40", 35, nap = true)).byDay(utc).single()
        assertNull(day.sleptMinutes)
        assertNull(day.inBedOnly)
        assertEquals(35, day.napMinutes)
    }

    @Test
    fun `the morning's HRV is the night's, never a nap's or a second sleep's`() {
        val night = sleep("2026-12-21T23:00", "2026-12-22T06:00", 400)
        val second = sleep("2026-12-22T07:00", "2026-12-22T08:30", 80)
        val nap = sleep("2026-12-21T13:00", "2026-12-21T16:00", 170, nap = true)
        fun over(s: HealthStore.Sleep, ms: Double) = HealthStore.Hrv(s.start, s.end, 0, ms, 60, 50)
        val measured = listOf(over(night, 50.0), over(second, 30.0), over(nap, 80.0))
        assertEquals(mapOf(LocalDate.of(2026, 12, 22) to 50.0), measured.byMorning(listOf(night, second, nap).byDay(utc)))
    }

    @Test
    fun `a night keeps its HRV with the times the user gave it`() {
        val night = sleep("2026-12-21T23:00", "2026-12-22T06:00", 400)
        val measured = listOf(HealthStore.Hrv(night.start, night.end, 0, 50.0, 60, 50))
        val corrected = night.corrected(Span(night.start + 3_600, night.end + 600), emptyList())
        assertEquals(mapOf(LocalDate.of(2026, 12, 22) to 50.0), measured.byMorning(listOf(corrected).byDay(utc)))
    }

    @Test
    fun `corrected times leave out the stages outside them`() {
        val s = sleep("2026-12-21T23:00", "2026-12-22T01:00", 120)
        val stages = listOf(HealthStore.Stage(s.start, s.end, SleepStage.LIGHT))
        val shown = s.corrected(Span(s.start + 1800, s.end + 600), stages)
        assertEquals(90, shown.recordedSleepMinutes)
        assertEquals(s.start + 1800, shown.start)
        assertEquals(s.end + 600, shown.end)
        assertEquals("it still says what was recorded", s.start to s.end, shown.recordedStart to shown.recordedEnd)
        assertEquals(s.start + 1800, stages.within(shown.start, shown.end).single().start)
    }

    /** The band takes no night with more sleep than hours, and nobody can sleep more than they were in bed. */
    @Test
    fun `corrected times without stages leave no more sleep than there is room for`() {
        val s = sleep("2026-12-21T23:00", "2026-12-22T06:30", null).copy(deepMin = 90, lightMin = 241, remMin = 88, awakeMin = 31)
        val shown = s.corrected(Span(s.start + 5_400, s.end - 1_800), emptyList())
        assertEquals(330, listOf(shown.deepMin, shown.lightMin, shown.remMin, shown.awakeMin).sumOf { it!! })
        assertEquals("each kind keeps its share", listOf(66, 176, 65, 23), listOf(shown.deepMin, shown.lightMin, shown.remMin, shown.awakeMin))
        val longer = s.corrected(Span(s.start - 1_800, s.end + 1_800), emptyList())
        assertEquals("nothing is made up for time that was added", 419, longer.recordedSleepMinutes)
        assertNull(sleep("2026-12-21T23:00", "2026-12-22T06:30", null).corrected(Span(s.start + 5_400, s.end), emptyList()).recordedSleepMinutes)
    }

    @Test
    fun `a score that came with the night isn't the corrected one's`() {
        val s = sleep("2026-12-21T23:00", "2026-12-22T06:30", 420).copy(score = 81, inBed = at("2026-12-21T22:40"))
        val later = s.corrected(Span(s.start + 3_600, s.end), emptyList())
        assertNull(later.score)
        assertEquals(s.inBed, later.inBed)
        assertNull("in bed after falling asleep", s.corrected(Span(s.start - 3_600, s.end), emptyList()).inBed)
        assertEquals("all there is", 81, s.copy(deepMin = null, lightMin = null, remMin = null).corrected(Span(s.start + 3_600, s.end), emptyList()).score)
    }

    @Test
    fun `picking a time on the clock goes to the nearest one`() {
        assertEquals(at("2026-12-21T23:40"), nearest(at("2026-12-22T00:10"), LocalTime.of(23, 40), utc))
        assertEquals(at("2026-12-22T00:20"), nearest(at("2026-12-21T23:40"), LocalTime.of(0, 20), utc))
    }

    @Test
    fun `each end of a record has its own date`() {
        fun written(start: String, end: String) = context.resources.sessionText(
            sleep(start, end, 400), DateTimeFormatter.ofPattern("HH:mm"), LocalDate.of(2026, 12, 25), Locale.forLanguageTag("pt-BR"),
        ).replace('\u00a0', ' ')
        assertEquals("Ter. 22 dez., 23:40 → qua. 23 dez., 06:39", written("2026-12-22T23:40", "2026-12-23T06:39"))
        assertEquals("one date for a nap", "Qua. 23 dez. · 13:10 → 13:40", written("2026-12-23T13:10", "2026-12-23T13:40"))
    }

    @Test
    fun `sleep that began and ended the same evening is that evening's`() {
        assertEquals(LocalDate.of(2026, 12, 22), sleep("2026-12-22T19:00", "2026-12-22T22:30", 200).nightDate(utc))
        assertEquals(LocalDate.of(2026, 12, 21), sleep("2026-12-22T00:30", "2026-12-22T07:00", 380).nightDate(utc))
        assertEquals(LocalDate.of(2026, 12, 21), sleep("2026-12-21T23:30", "2026-12-22T07:00", 380).nightDate(utc))
    }

    @Test
    fun `the usual bedtime keeps the clock of the place slept in`() {
        val away = ZoneOffset.ofHours(9)
        val there = LocalDateTime.parse("2026-12-21T23:00").toEpochSecond(away)
        assertEquals(LocalTime.of(23, 0), averageSleepClock(listOf(there to away, at("2026-12-20T23:00") to utc), 18))
    }

    @Test
    fun `the diary keeps only the answers given`() {
        SleepDiaryStore.save(context, 20_000, SleepDiaryStore.Entry(factors = setOf("alcohol")))
        val entry = SleepDiaryStore.get(context, 20_000)!!
        assertNull(entry.quality)
        assertNull(entry.energy)
        SleepDiaryStore.update(context, 20_000) { it.copy(factors = emptySet()) }
        assertNull(SleepDiaryStore.get(context, 20_000))
    }

    @Test
    fun `quick answers from before are part of the diary, once`() {
        val notes = context.getSharedPreferences("sleep_notes", Context.MODE_PRIVATE)
        notes.edit().putBoolean("atypical_20000", true).putString("quality_20000", "GOOD").putString("quality_20001", "POOR")
            .putStringSet("tags_20001", setOf("Cafeína tarde", "vinho")).putString("rating_20001", "TIRED").commit()
        SleepDiaryStore.save(context, 20_001, SleepDiaryStore.Entry(quality = 5))
        val all = SleepDiaryStore.all(context)
        assertTrue(all.getValue(20_000).isAtypicalContext())
        assertEquals(4, all.getValue(20_000).quality)
        assertEquals(5, all.getValue(20_001).quality)
        assertEquals(setOf("vinho"), notes.getStringSet("tags_20001", null))
        assertEquals("TIRED", notes.getString("rating_20001", null))
        SleepDiaryStore.update(context, 20_000) { it.copy(factors = emptySet()) }
        assertFalse(SleepDiaryStore.get(context, 20_000)!!.isAtypicalContext())
    }
}
