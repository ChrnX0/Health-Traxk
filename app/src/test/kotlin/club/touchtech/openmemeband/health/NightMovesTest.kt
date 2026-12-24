package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandMotion
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import club.touchtech.openmemeband.protocol.activity.MotionStretch
import club.touchtech.openmemeband.protocol.activity.NightMotion
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Position
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** How much the wrist moved in a night beside the nights before it, from the band's own files. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class NightMovesTest {
    private lateinit var store: HealthStore
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.of(2026, 11, 18)
    private val bed = lay(today)

    private fun lay(date: LocalDate) = date.minusDays(1).atTime(23, 0).atZone(zone).toEpochSecond()

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().run {
            deleteDatabase("health.db")
            filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        }
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private fun keep(file: ActivityFile) {
        store.putRaw(file)
        HealthIngest(store).ingest(file)
    }

    /** The band's file of a night from 23:00 to 7:00 of [date], with a movement of two seconds at each of [moves], in seconds after 23:00. */
    private fun night(date: LocalDate = today, moves: List<Int>) = keep(nightFile(lay(date), minutes = 480, moves = moves))

    private fun every(seconds: Int) = (seconds until 28_800 step seconds).toList()

    /** A sleep over the same hours that no file told of. */
    private fun sleep(date: LocalDate = today, nap: Boolean = false, file: String = "f") =
        store.putSleep(HealthStore.Sleep(lay(date), lay(date) + 28_800, 0, 0, 480, 0, 0, null, null, null, nap), emptyList(), file)

    /** What is kept of such a sleep's movement: [seconds] of it, with [moves]. */
    private fun record(date: LocalDate = today, seconds: Int, moves: Int) =
        store.putMotion(HealthStore.Motion(lay(date), lay(date) + 28_800, 0, NightMotion(seconds, moves * 2, moves, 900), null), "f")

    private fun found(date: LocalDate = today, unusual: Set<Long> = emptySet()): NightMoves? =
        store.sleeps(0, Long.MAX_VALUE).byDay(zone).let { days -> store.nightMoves(days.first { it.date == date }, days, unusual) }

    private fun still(from: Long, to: Long) = MotionStretch(bed + from, bed + to, moving = false)
    private fun moving(from: Long, to: Long) = MotionStretch(bed + from, bed + to, moving = true)

    @Test
    fun `a night stands beside the nights before it`() {
        (1..20L).forEach { night(today.minusDays(it), every(450)) }
        night(moves = every(300))
        val found = found()!!
        assertEquals(NightMotion(28_800, moving = 190, moves = 95, longestStill = 300), found.night)
        assertEquals(12, found.night.anHour)
        assertEquals(Grade.GOOD, found.quality.grade)
        assertEquals("63 in 8 hours are 7.9 an hour", List(13) { 8 } + 12, found.recent)
        assertEquals(6..10, found.usual)
    }

    @Test
    fun `it is compared as it is shown`() {
        fun position(moves: Int) = NightMoves(NightMotion(36_000, 100, moves, 900), MetricQuality(Grade.GOOD, 1, 100), 6..10, emptyList(), null).position
        assertEquals("10.4 an hour", Position.WITHIN, position(104))
        assertEquals("10.5 an hour", Position.ABOVE, position(105))
        assertEquals("5.5 an hour", Position.WITHIN, position(55))
        assertEquals("5.4 an hour", Position.BELOW, position(54))
    }

    @Test
    fun `few nights before it give no usual, and a night without the band is a gap`() {
        night(today.minusDays(1), every(450))
        night(today.minusDays(3), every(450))
        night(moves = every(300))
        val found = found()!!
        assertNull(found.usual)
        assertNull(found.position)
        assertEquals(listOf(8, null, 8, 12), found.recent.takeLast(4))
        assertEquals(NightLow.SHOWN_NIGHTS, found.recent.size)
    }

    @Test
    fun `only the six weeks before the night say what is usual`() {
        (1..6L).forEach { night(today.minusDays(it), every(450)) }
        night(today.plusDays(1), every(450))
        night(today.minusDays(43), every(450))
        night(moves = every(300))
        assertNull(found()!!.usual)
        night(today.minusDays(42), every(450))
        assertEquals(6..10, found()!!.usual)
    }

    @Test
    fun `a night the user marked stays in the chart and out of what is usual`() {
        (1..3L).forEach { night(today.minusDays(it), every(100)) }
        (4..10L).forEach { night(today.minusDays(it), every(450)) }
        night(moves = every(300))
        val found = found(unusual = (1..3L).map { today.minusDays(it).toEpochDay() }.toSet())!!
        assertEquals(listOf(8, 36, 36, 36, 12), found.recent.takeLast(5))
        assertEquals(6..10, found.usual)
    }

    @Test
    fun `the longest time still has its hours`() {
        night(moves = listOf(3_600, 3_620, 10_800, 21_600, 28_200))
        val found = found()!!
        assertEquals("two within half a minute are one", 4, found.night.moves)
        assertEquals(still(10_802, 21_600), found.stillest)
    }

    @Test
    fun `a night broken in two has both halves, and the hour up is only in the chart`() {
        keep(
            BandFiles.sleep(
                listOf(BandSleep(bed, listOf(1 to 240)), BandSleep(bed + 18_000, listOf(1 to 180))),
                // Up and about for all but the first and the last 100 seconds of the hour.
                motion = BandMotion(listOf(bed + 7_200..bed + 7_201, bed + 14_500 until bed + 17_900, bed + 25_300..bed + 25_301)),
            ),
        )
        val found = found()!!
        assertEquals(NightMotion(25_200, moving = 4, moves = 2, longestStill = 7_300), found.night)
        assertEquals("all of what was slept", 100, found.quality.coveragePercent)
        assertEquals(still(18_000, 25_300), found.stillest)
        assertEquals(
            listOf(still(0, 7_200), moving(7_200, 7_202), still(7_202, 14_500), moving(14_500, 17_900), still(17_900, 25_300), moving(25_300, 25_302), still(25_302, 28_800)),
            store.motionStretches(bed, bed + 28_800),
        )
    }

    @Test
    fun `the time between two files is a hole`() {
        keep(nightFile(bed, minutes = 240, moves = listOf(7_200)))
        keep(nightFile(bed + 18_000, minutes = 180, moves = listOf(7_300)))
        assertEquals(NightMotion(25_200, moving = 4, moves = 2, longestStill = 7_300), found()!!.night)
        assertEquals(
            listOf(still(0, 7_200), moving(7_200, 7_202), still(7_202, 14_400), still(18_000, 25_300), moving(25_300, 25_302), still(25_302, 28_800)),
            store.motionStretches(bed, bed + 28_800),
        )
    }

    @Test
    fun `hours that two files tell of are told once`() {
        fun half(from: Long, minutes: Int) = BandSleep(bed + from, listOf(1 to minutes))
        val moves = BandMotion(listOf(bed + 7_200..bed + 7_201, bed + 25_300..bed + 25_301))
        keep(BandFiles.sleep(listOf(half(0, 240), half(18_000, 180)), motion = moves))
        // The second half again, on its own, as the band sends it once it is over.
        keep(BandFiles.sleep(listOf(half(18_000, 200)), motion = moves))
        val told = store.motionStretches(bed, bed + 30_000)
        assertEquals("every second once", 30_000, told.sumOf { it.seconds })
        assertEquals(told.sortedBy { it.start }, told)
        assertEquals(listOf(moving(7_200, 7_202), moving(25_300, 25_302)), told.filter { it.moving })
    }

    @Test
    fun `the times the user gave a night are the ones that count`() {
        night(moves = every(300))
        SleepAdjustmentsStore.save(store.context, bed, bed + 28_800, bed + 7_100, bed + 14_300)
        val found = found()!!
        assertEquals(NightMotion(7_200, moving = 48, moves = 24, longestStill = 298), found.night)
        assertEquals(100, found.quality.coveragePercent)
        assertEquals(still(7_202, 7_500), found.stillest)
    }

    @Test
    fun `without the band's file the numbers stay and the hours go`() {
        night(moves = listOf(3_600, 10_800))
        val before = found()!!
        store.writableDatabase.delete("raw_files", null, null)
        val after = found()!!
        assertNotNull(before.stillest)
        assertNull(after.stillest)
        assertEquals(before.copy(stillest = null), after)
        assertEquals(emptyList<MotionStretch>(), store.motionStretches(bed, bed + 28_800))
        SleepAdjustmentsStore.save(store.context, bed, bed + 28_800, bed + 7_200, bed + 14_400)
        assertEquals("of the night as the band told it", before.night, found()!!.night)
        assertEquals(100, found()!!.quality.coveragePercent)
    }

    @Test
    fun `a file that can't be read any more is as good as none`() {
        night(moves = listOf(3_600, 10_800))
        store.writableDatabase.execSQL("UPDATE raw_files SET bytes = x'0102'")
        assertEquals(2, found()!!.night.moves)
        assertNull(found()!!.stillest)
    }

    @Test
    fun `too little on record says nothing, of the night or of what is usual`() {
        (1..14L).forEach { night(today.minusDays(it), every(450)) }
        sleep()
        record(seconds = 5_000, moves = 40)
        assertNull("17% of the night", found())
        sleep(today.plusDays(1))
        record(today.plusDays(1), seconds = 6_000, moves = 40)
        assertEquals(Grade.WEAK, found(today.plusDays(1))!!.quality.grade)
        assertEquals("the night before is a gap", listOf(8, null, 24), found(today.plusDays(1))!!.recent.takeLast(3))
        assertEquals(6..10, found(today.plusDays(1))!!.usual)
    }

    @Test
    fun `a night brought in from another app and a nap have none`() {
        sleep(file = HealthStore.IMPORT_FILE)
        record(seconds = 28_800, moves = 80)
        assertNull(found())
        sleep(today.minusDays(3), nap = true)
        record(today.minusDays(3), seconds = 28_800, moves = 80)
        assertNull(found(today.minusDays(3)))
    }

    @Test
    fun `a night the band kept no record of has none`() {
        keep(BandFiles.sleep(listOf(BandSleep(bed, listOf(1 to 480)))))
        assertNull(found())
    }
}
