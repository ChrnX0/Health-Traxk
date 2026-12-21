package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.data.SessionOverlap.Match
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.fit.FitActivity
import club.touchtech.openmemeband.protocol.fit.TrackActivity
import club.touchtech.openmemeband.protocol.fit.TrackSport
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrackImportTest {
    private val utc = ZoneId.of("UTC")

    private fun activity(start: Long, end: Long, sport: TrackSport = TrackSport.RUN, points: List<FitActivity.Point> = emptyList()) =
        TrackActivity(sport, start, end, distanceM = 2000, points = points)

    @Test
    fun `the same activity in two files counts once`() {
        val found = TrackImport.match(
            listOf(activity(1000, 2000), activity(1010, 2000), activity(5000, 6000), activity(8000, 9000)),
            listOf(Span(5500, 9500)),
        )
        assertEquals(listOf(8000L, 5000L, 1010L, 1000L), found.map { it.activity.start })
        assertEquals(listOf(Match.OVERLAPS, Match.OVERLAPS, Match.SAME, Match.NEW), found.map { it.match })
    }

    @Test
    fun `a file's activity becomes a workout the app can show`() {
        val route = listOf(FitActivity.Point(1000, 1.0, 2.0, cadence = 80), FitActivity.Point(1600, 1.1, 2.0, cadence = 82))
        val run = TrackImport.workout(activity(1000, 1600, points = route), utc)
        assertEquals(listOf(1, 1, 600, 300), listOf(run.sport, run.fileSubtype, run.durationS, run.avgPaceS))
        assertNull(run.avgCadence, "80 a minute on foot may be strides")
        assertTrue(Sports.hasRoute(run))

        val unknown = TrackImport.workout(activity(1000, 1600, TrackSport.OTHER, route), utc)
        assertTrue(Sports.hasRoute(unknown))
        val lifting = TrackImport.workout(activity(1000, 1600, TrackSport.STRENGTH), utc)
        assertEquals(308 to 8, lifting.sport to lifting.fileSubtype)
        assertEquals(82, TrackImport.workout(activity(1000, 1600, TrackSport.RIDE, route.map { it.copy(cadence = 82) }), utc).avgCadence)
    }
}
