package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.protocol.activity.DailyDetailsParser
import club.touchtech.openmemeband.protocol.activity.DailySummaryParser
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.WorkoutParsers
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.jupiter.api.Test

/** The files of the simulated band are only worth something if a real one could have sent them: the app's own parsers find a place for every byte. */
class BandFilesTest {
    private val day = LocalDate.of(2026, 12, 23)
    private val start = day.atTime(9, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    @Test
    fun `a workout is read to its last second`() {
        val pulse = List(100) { 90 + it % 40 }
        val (summary, details) = BandFiles.workout(BandWorkout(308, start, start + 100, pulse, kcal = 12))
        assertEquals(emptyList(), assertNotNull(WorkoutParsers.summary(summary)).notes)
        val read = assertNotNull(WorkoutParsers.details(details))
        assertEquals(emptyList(), read.notes)
        assertEquals(pulse, read.value.segments.single().map { it.heartRate })
    }

    @Test
    fun `a day and a night are read to their last minute`() {
        val minutes = (0 until 120).associate { start + 60L * it to BandMinute(steps = 10, kcal = 1, meters = 8, heartRate = 80, spo2 = 97, stress = 30) }
        val details = assertNotNull(DailyDetailsParser.parse(BandFiles.details(minutes)))
        assertEquals(emptyList(), details.notes)
        assertEquals(minutes.size, details.value.size)
        assertEquals(emptyList(), assertNotNull(DailySummaryParser.parse(BandFiles.summary(day, minutes, resting = 55, standing = 3))).notes)
        val night = assertNotNull(SleepParsers.parse(BandFiles.sleep(listOf(BandSleep(start, listOf(1 to 60, 2 to 40, 3 to 20))))))
        assertEquals(emptyList(), night.notes)
        assertEquals(start + 120 * 60, night.value.single().end)
    }
}
