package club.touchtech.openmemeband.ui.workouts

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.DayAhead
import club.touchtech.openmemeband.ui.today.icon
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** On the ribbon and in the list of what comes a workout was a runner, whatever the sport. */
class SportPicturesTest {
    private fun planned(sport: Int?) = DayAhead.Item(DayAhead.Kind.WORKOUT, start = 0, sport = sport).icon

    @Test
    fun `a planned workout has the picture of its sport`() {
        assertEquals(listOf(R.drawable.ic_fitness_center, R.drawable.ic_directions_bike, R.drawable.ic_directions_run), listOf(308, 6, 1).map(::planned))
    }

    @Test
    fun `a sport that nobody knows has the picture of the workouts`() {
        assertEquals(listOf(R.drawable.ic_nav_workouts, R.drawable.ic_nav_workouts), listOf(null, 987_654).map(::planned))
    }
}
