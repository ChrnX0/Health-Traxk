package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.health.SleepDiaryStore.isAtypicalContext
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.health.SleepNight
import club.touchtech.openmemeband.ui.trends.averageSleepClock
import club.touchtech.openmemeband.ui.trends.nightDate
import club.touchtech.openmemeband.ui.trends.sessionText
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

    @Before
    fun empty() {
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
    fun `a day with only naps has no night`() {
        val day = listOf(sleep("2026-12-22T14:00", "2026-12-22T14:40", 35, nap = true)).byDay(utc).single()
        assertNull(day.sleptMinutes)
        assertNull(day.inBedOnly)
        assertEquals(35, day.napMinutes)
    }

    @Test
    fun `the morning's HRV is the longest sleep's`() {
        val main = HealthStore.Hrv(at("2026-12-21T23:00"), at("2026-12-22T06:00"), 0, 50.0, 60, 50)
        val second = HealthStore.Hrv(at("2026-12-22T07:00"), at("2026-12-22T08:30"), 0, 30.0, 15, 12)
        assertEquals(mapOf(LocalDate.of(2026, 12, 22) to 50.0), listOf(main, second).byMorning(utc))
    }

    @Test
    fun `corrected times leave out the stages outside them`() {
        val s = sleep("2026-12-21T23:00", "2026-12-22T01:00", 120)
        val night = SleepNight(s, listOf(HealthStore.Stage(s.start, s.end, SleepStage.LIGHT)))
        val shown = night.adjusted(SleepAdjustmentsStore.Adjustment(s.start + 1800, s.end + 600))
        assertEquals(90, shown.session.recordedSleepMinutes)
        assertEquals(s.start + 1800, shown.session.start)
        assertEquals(s.end + 600, shown.session.end)
        assertEquals(s.start + 1800, shown.stages.single().start)
    }

    @Test
    fun `picking a time on the clock goes to the nearest one`() {
        assertEquals(at("2026-12-21T23:40"), nearest(at("2026-12-22T00:10"), LocalTime.of(23, 40), utc))
        assertEquals(at("2026-12-22T00:20"), nearest(at("2026-12-21T23:40"), LocalTime.of(0, 20), utc))
    }

    @Test
    fun `each end of a record has its own date`() {
        Locale.setDefault(Locale.forLanguageTag("pt-BR"))
        val text = sessionText(sleep("2026-12-22T23:40", "2026-12-23T06:39", 400), DateTimeFormatter.ofPattern("HH:mm"))
        assertTrue(text, text.indexOf("22") in 0 until text.indexOf("23:40") && text.indexOf("23 ") > text.indexOf("→"))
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
