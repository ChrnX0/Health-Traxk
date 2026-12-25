package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.features.SportBests
import club.touchtech.openmemeband.protocol.features.SportBests.Best
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Which records the band is told of, and when each may go: what went can't be taken back. */
class WristRecordsTest {
    private val now = 1_800_000_000L

    /** One that ended [ended] hours ago. */
    private fun done(ended: Int, sport: Int, seconds: Int, metres: Int? = null, climbed: Int? = null) = (now - ended * HOUR).let { end ->
        HealthStore.Workout(
            start = end - seconds, end = end, tz = 0, sport = sport, fileSubtype = 0, durationS = seconds, distanceM = metres, kcal = null, avgHr = null, maxHr = null,
            minHr = null, steps = null, avgPaceS = null, avgCadence = null, ascentM = climbed, descentM = null, load = null, effect = null,
        )
    }

    /** "Outdoor run: DISTANCE 5000", and "in 3 h" when it has to wait. */
    private fun List<WristRecord>.told() = map { r -> "${r.sport.name}: ${r.kind} ${r.mark.value}" + (r.goesAt?.let { ", in ${(it - now) / HOUR} h" } ?: "") }

    @Test
    fun `the distance and the duration of the sports in which the band tells of a record`() {
        val all = listOf(
            done(300, sport = 1, seconds = 1_800, metres = 5_000, climbed = 90), done(200, sport = 1, seconds = 1_500, metres = 5_100),
            done(100, sport = 2, seconds = 3_600, metres = 4_000), done(90, sport = 3, seconds = 2_400, metres = 6_000), done(80, sport = 6, seconds = 7_200, metres = 40_000),
            // A trail run, an indoor ride, strength.
            done(70, sport = 5, seconds = 9_000, metres = 15_000), done(60, sport = 7, seconds = 9_000, metres = 50_000), done(50, sport = 308, seconds = 9_000),
        )
        assertEquals(
            setOf(
                "Outdoor run: DISTANCE 5100", "Outdoor run: DURATION 1800", "Outdoor walk: DISTANCE 4000", "Outdoor walk: DURATION 3600",
                "Treadmill: DISTANCE 6000", "Treadmill: DURATION 2400", "Outdoor cycling: DISTANCE 40000", "Outdoor cycling: DURATION 7200",
            ),
            all.wristRecords(emptySet(), now).told().toSet(),
        )
    }

    @Test
    fun `a record waits a day, and until then the one before it stands`() {
        val all = listOf(done(300, sport = 1, seconds = 1_800, metres = 5_000), done(21, sport = 1, seconds = 1_500, metres = 6_000))
        assertEquals(listOf("Outdoor run: DISTANCE 5000", "Outdoor run: DISTANCE 6000, in 3 h", "Outdoor run: DURATION 1800"), all.wristRecords(emptySet(), now).told())
        assertEquals(SportBests(listOf(Best(1, 1_800, 5_000))), all.wristRecords(emptySet(), now).toSend())
    }

    @Test
    fun `the day is over 24 hours after the workout ended`() {
        val run = done(24, sport = 1, seconds = 1_800, metres = 5_000)
        assertEquals(listOf("Outdoor run: DISTANCE 5000", "Outdoor run: DURATION 1800"), listOf(run).wristRecords(emptySet(), now).told())
        assertEquals(listOf(now, now), listOf(run).wristRecords(emptySet(), now - 1).map { it.goesAt })
    }

    @Test
    fun `the first workout of a sport waits as any other`() {
        val all = listOf(done(1, sport = 6, seconds = 3_600, metres = 20_000))
        assertEquals(listOf("Outdoor cycling: DISTANCE 20000, in 23 h", "Outdoor cycling: DURATION 3600, in 23 h"), all.wristRecords(emptySet(), now).told())
        assertNull(all.wristRecords(emptySet(), now).toSend())
    }

    @Test
    fun `one that the user left out never goes, however long ago it was`() {
        val wrong = listOf(done(250, sport = 1, seconds = 40_000, metres = 50_000), done(21, sport = 1, seconds = 50_000, metres = 60_000))
        val all = listOf(done(300, sport = 1, seconds = 1_800, metres = 5_000)) + wrong
        assertEquals(listOf("Outdoor run: DISTANCE 5000", "Outdoor run: DURATION 1800"), all.wristRecords(wrong.map { it.start }.toSet(), now).told())
    }

    @Test
    fun `the message has the sports in one order, whatever was done last, and 0 for what nobody measured`() {
        val run = done(300, sport = 1, seconds = 1_800, metres = 5_000)
        val walks = listOf(done(100, sport = 2, seconds = 3_600), done(90, sport = 2, seconds = 3_000))
        val bests = SportBests(listOf(Best(1, 1_800, 5_000), Best(2, 3_600, 0)))
        assertEquals(bests, (walks + run).wristRecords(emptySet(), now).toSend())
        assertEquals(bests, (walks.take(1) + run + done(280, sport = 1, seconds = 60, metres = 200)).wristRecords(emptySet(), now).toSend())
    }

    @Test
    fun `without a workout there is nothing to send`() {
        assertEquals(emptyList<WristRecord>(), emptyList<HealthStore.Workout>().wristRecords(emptySet(), now))
        assertNull(emptyList<WristRecord>().toSend())
    }

    private companion object {
        const val HOUR = 3_600L
    }
}
