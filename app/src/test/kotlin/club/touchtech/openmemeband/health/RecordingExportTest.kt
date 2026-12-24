package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.StudyFile
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What leaves the app of the nights the band recorded: the band's own files, and what they say in tables that any program opens. */
class RecordingExportTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** 2026-12-23, 23:40 three hours west of UTC. The person falls asleep ten minutes later. */
    private val start = 1_798_080_000L

    private fun zip(vararg files: StudyFile): Map<String, ByteArray> {
        val zip = File(folder.root, "nights.zip")
        RecordingExport.write(files.asSequence(), zip)
        return ZipFile(zip).use { z -> z.entries().asSequence().associate { it.name to z.getInputStream(it).readBytes() } }
    }

    private fun Map<String, ByteArray>.table(name: String): List<String> = String(getValue(name)).also { assertEquals("\r\n", it.takeLast(2)) }.trimEnd().split("\r\n")

    @Test
    fun `the band's own file goes as it came, with a table for each thing in it`() {
        val night = recording(start)
        val zip = zip(night)
        assertEquals(
            listOf("recording.bin", "night.csv", "beats.csv", "wrist.csv", "marks.csv", "heart_rate.csv").map { "20261223-234000/$it" },
            zip.keys.toList(),
        )
        assertArrayEquals(night.raw, zip.getValue("20261223-234000/recording.bin"))
    }

    @Test
    fun `each beat has its light, its time to the millisecond, and what the band measured of it`() {
        val beats = zip(recording(start)).table("20261223-234000/beats.csv")
        assertEquals("light,time,reading,interval_ms,height,rise_ms,swing,level", beats[0])
        assertEquals(1 + 3 * 600, beats.size)
        // The first beat falls on reading 25, and the recording's own clock begins at reading 0.
        assertEquals("green,2026-12-23T23:40:01.000-03:00,25,1000,40,240,,", beats[1])
        assertEquals("red,2026-12-23T23:40:01.000-03:00,25,1000,30,,12,90", beats[601])
        assertEquals("infrared,2026-12-23T23:40:01.000-03:00,25,1000,35,,14,95", beats[1201])
    }

    @Test
    fun `the arm, the marks and the band's heart rate have their times too`() {
        val zip = zip(recording(start, awake = start + 7 * 3_600))
        val arm = zip.table("20261223-234000/wrist.csv")
        assertEquals(listOf("time,reading,angle_deg,movement", "2026-12-23T23:40:00.000-03:00,0,90,0"), arm.take(2))
        assertEquals(601, arm.size)
        assertEquals(
            listOf("time,mark", "2026-12-23T23:40:00.000-03:00,maybe_asleep", "2026-12-23T23:50:00.000-03:00,asleep", "2026-12-24T06:40:00.000-03:00,awake"),
            zip.table("20261223-234000/marks.csv"),
        )
        assertEquals(
            listOf("time,bpm", "2026-12-23T23:50:00.000-03:00,58", "2026-12-23T23:51:00.000-03:00,57", "2026-12-23T23:52:00.000-03:00,56"),
            zip.table("20261223-234000/heart_rate.csv"),
        )
    }

    @Test
    fun `a night away from home goes by the clock of that place`() {
        // 2 hours east of UTC it was already 4:40 of the next day.
        val zip = zip(recording(start, quarterHours = 8))
        assertEquals("green,2026-12-24T04:40:01.000+02:00,25,1000,40,240,,", zip.table("20261224-044000/beats.csv")[1])
    }

    @Test
    fun `what the file says of the whole night is in a table of its own`() {
        val zip = zip(recording(start, finished = false, awake = start + 7 * 3_600, blocks = 2, cut = 24_120))
        assertEquals(
            listOf(
                "name,value", "finished,false", "whole,false", "asleep,2026-12-23T23:50:00.000-03:00", "awake,2026-12-24T06:40:00.000-03:00",
                "seconds_asleep,24600", "readings,30000", "readings_a_second,25",
            ),
            zip.table("20261223-234000/night.csv"),
        )
    }

    @Test
    fun `every night has a folder of its own, also those of two bands at once`() {
        val zip = zip(recording(start), recording(start - 86_400), recording(start, band = 2))
        assertEquals(listOf("20261223-234000", "20261222-234000", "20261223-234000-band2"), zip.keys.map { it.substringBefore('/') }.distinct())
        assertEquals(18, zip.size)
        // Two of the same second, told apart by the number of the study alone: one more folder, not a file that can't be written.
        assertEquals(12, zip(recording(start), StudyFile.parse(recording(start).raw.copyOf().also { it[7] = 2 })).size)
    }

    @Test
    fun `a beat after a time without pulse has its place and nothing measured`() {
        val night = recording(start)
        // The first green beat comes with its interval alone, as when the light had lost the pulse for longer than the band can say.
        val at = 11 + 80 + 17
        val zip = zip(StudyFile.parse(night.raw.copyOf().also { b -> (at + 1..at + 3).forEach { b[it] = 0 } }))
        assertEquals("green,2026-12-23T23:40:01.000-03:00,25,1000,,,,", zip.table("20261223-234000/beats.csv")[1])
    }

    @Test
    fun `a time zone no place has does not stop the night from leaving`() {
        val zip = zip(StudyFile.parse(recording(start).raw.copyOf().also { it[4] = 100 }))
        assertEquals(6, zip.size)
    }

    @Test
    fun `a file cut before it says anything still leaves the app`() {
        val stump = recording(start, cut = 6)
        val zip = zip(stump)
        assertEquals(listOf("20261223-234000/recording.bin"), zip.keys.toList())
        assertArrayEquals(stump.raw, zip.getValue("20261223-234000/recording.bin"))
    }
}
