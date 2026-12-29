package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putWorkout
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Before
import org.junit.Test

/** Treinos lists the workouts of its two newest months; the older ones keep their totals, and their workouts a press away. */
class WorkoutMonthsTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val month = LocalDate.now().withDayOfMonth(1)

    /** A run of its own length in each of four months, newest first: 1, 2, 3 and 4 km. */
    @Before
    fun runs() {
        repeat(4) { back ->
            val at = month.minusMonths(back.toLong() + 1).plusDays(2).atTime(7, 0).atZone(zone).toEpochSecond()
            app.features.health.store.putWorkout(
                HealthStore.Workout(
                    start = at, end = at + 1_800, tz = 0, sport = 1, fileSubtype = 22, durationS = 1_800, distanceM = 1_000 * (back + 1), kcal = 300, avgHr = 140,
                    maxHr = 160, minHr = 90, steps = 5_000, avgPaceS = 360, avgCadence = 168, ascentM = null, descentM = null, load = null, effect = null,
                ),
                null,
            )
        }
        open(height = 3000, width = 384)
        go(Tab.WORKOUTS)
    }

    @Test
    fun `older months show their runs only when asked, and can be folded again`() {
        assertSees("bpm 1,0 km")
        assertSees("bpm 2,0 km")
        assertGone("bpm 3,0 km")
        assertGone("bpm 4,0 km")
        tap("Mostrar 1 treino")
        assertSees("bpm 3,0 km")
        assertGone("bpm 4,0 km")
        tap("Recolher")
        assertGone("bpm 3,0 km")
    }
}
