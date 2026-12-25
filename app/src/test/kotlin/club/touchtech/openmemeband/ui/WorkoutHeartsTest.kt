package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandWorkout
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SportZonesStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putRaw
import club.touchtech.openmemeband.health.putSamples
import club.touchtech.openmemeband.health.putWorkout
import club.touchtech.openmemeband.health.workout
import club.touchtech.openmemeband.health.workouts
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.protocol.activity.TrainingWeeks.Heart
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.workouts.Hearts
import club.touchtech.openmemeband.ui.workouts.WorkoutsViewModel
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** What the heart rate of each workout gives its week: the same as its own page tells, and read once. */
class WorkoutHeartsTest : RealApp() {
    private val store get() = app.features.health.store
    private val page by lazy { WorkoutsViewModel(app) }

    /** The zones begin at 90, 109, 127, 145 and 163. */
    @Before
    fun aProfile() = maximum(180)

    /** Without one there are no zones to go by. What was just saved takes a moment to be told. */
    private fun maximum(bpm: Int?) = runBlocking<Unit> {
        app.features.update { it.copy(profile = bpm?.let { UserProfile(178, 78f, LocalDate.of(1985, 5, 20), 1, maxHeartRateOverride = bpm) }) }
        app.features.state.first { it.profile?.maxHeartRate == bpm }
    }

    /** Once everything is read. */
    private fun hearts(): Map<Long, Heart> = runBlocking { page.hearts(store.workouts()).first { it.unread == 0 }.of }

    private fun onItsPage(start: Long): Heart? = runBlocking { page.extras(store.workout(start)!!).heart }

    @Test
    fun `a week gets from each workout what its own page tells`() {
        store.putBeats(RUN, 10 to 115, 20 to 150, 5 to 170)
        store.putBeats(RIDE, 30 to 130, sport = 6)
        SportZonesStore.add(app, SportZones.Version(6, 0, 1, SportZones.Method.CUSTOM, listOf(100, 110, 120, 125, 160)))
        val found = hearts()
        assertEquals(Heart(listOf(0, 600, 0, 1_200, 300), 2_100), found[RUN])
        assertEquals("by the zones set for the sport", Heart(listOf(0, 0, 0, 1_800, 0), 1_800), found[RIDE])
        for (start in listOf(RUN, RIDE)) assertEquals(onItsPage(start), found[start])
    }

    @Test
    fun `one without readings of its own has the heart rate of the day's minutes`() {
        store.putDone(RUN, sport = 1, seconds = 600)
        store.putMinutes(-10_800, List(11) { MinuteSample(RUN + it * 60, heartRate = 150) })
        assertEquals(Heart(listOf(0, 0, 0, 600, 0), 600), hearts()[RUN])
        assertEquals(onItsPage(RUN), hearts()[RUN])
    }

    @Test
    fun `readings of the speed alone leave the heart rate to the day's minutes, whenever they come`() {
        store.putDone(RUN, sport = 1, seconds = 600)
        store.putSamples(RUN, List(61) { HealthStore.Sample(RUN + it * 10, null, 2.5, null) })
        assertEquals(emptySet<Long>(), hearts().keys)
        store.putMinutes(-10_800, List(11) { MinuteSample(RUN + it * 60, heartRate = 150) })
        store.notifyChanged()
        assertEquals(Heart(listOf(0, 0, 0, 600, 0), 600), hearts()[RUN])
        assertEquals(onItsPage(RUN), hearts()[RUN])
    }

    @Test
    fun `the band's own time in each zone counts when it kept no reading`() {
        val summary = BandFiles.workout(BandWorkout(STRENGTH, RUN, RUN + 1_800, List(1_800) { 130 }, kcal = 200)).first()
        store.putRaw(summary)
        store.putWorkout(
            HealthStore.Workout(
                start = RUN, end = RUN + 1_800, tz = -10_800, sport = STRENGTH, fileSubtype = 8, durationS = 1_800, distanceM = null, kcal = 200,
                avgHr = null, maxHr = null, minHr = null, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null,
            ),
            summary.key,
        )
        assertEquals(Heart(listOf(0, 0, 1_800, 0, 0), 1_800), hearts()[RUN])
        assertEquals(onItsPage(RUN), hearts()[RUN])
        open(height = 5000)
        go(Route.Workout(RUN))
        assertSees("90 pontos")
        assertFalse("nobody told its average", sees("média 0"))
    }

    @Test
    fun `a stroll below the first zone was read, and gives no points`() {
        store.putBeats(RUN, 30 to 80)
        assertEquals(Heart(List(5) { 0 }, 1_800), hearts()[RUN])
        assertEquals(onItsPage(RUN), hearts()[RUN])
    }

    @Test
    fun `without a heart rate, or without zones, there is nothing to add up`() {
        store.putDone(RIDE, sport = 6, seconds = 1_800)
        store.putBeats(RUN, 30 to 150)
        assertEquals(setOf(RUN), hearts().keys)
        maximum(null)
        assertEquals(emptySet<Long>(), hearts().keys)
        assertNull(onItsPage(RUN))
    }

    @Test
    fun `the time that nobody read stays out`() {
        store.putDone(RUN, sport = 1, seconds = 3_600)
        store.putSamples(RUN, List(61) { HealthStore.Sample(RUN + it * 10, 150, null, null) } + List(61) { HealthStore.Sample(RUN + 3_000 + it * 10, 150, null, null) })
        // Of the forty minutes between the two readings only the first half minute is the first one's.
        assertEquals(Heart(listOf(0, 0, 0, 1_230, 0), 1_230), hearts()[RUN])
    }

    @Test
    fun `another maximum, other zones and new readings count again`() {
        store.putBeats(RUN, 30 to 150)
        fun zone() = hearts().getValue(RUN).zoneSeconds.indexOfFirst { it > 0 } + 1
        assertEquals(4, zone())
        maximum(210)
        assertEquals(3, zone())
        SportZonesStore.add(app, SportZones.Version(SportZones.ALL_SPORTS, 0, 1, SportZones.Method.CUSTOM, listOf(100, 110, 120, 130, 140)))
        assertEquals(5, zone())
        // The rest of it comes, with other readings for what was there.
        store.putSamples(RUN, List(361) { HealthStore.Sample(RUN + it * 10, 105, null, null) })
        store.notifyChanged()
        assertEquals(1, zone())
    }

    @Test
    fun `a workout is read once`() {
        store.putBeats(RUN, 30 to 150)
        val read = hearts()
        // Half of the readings go up and half come down as much, and nothing shows it: only one who reads them all again would know.
        store.writableDatabase.execSQL("UPDATE workout_samples SET hr = CASE ts % 20 WHEN 0 THEN 130 ELSE 170 END WHERE ts < (SELECT MAX(ts) FROM workout_samples)")
        store.putBeats(RUN + DAY, 30 to 150)
        store.notifyChanged()
        assertEquals(read + (RUN + DAY to Heart(listOf(0, 0, 0, 1_800, 0), 1_800)), hearts())
    }

    @Test
    fun `with many to read it says how many are left`() {
        repeat(25) { store.putBeats(RUN + it * DAY, 10 to 150) }
        val said = runBlocking { page.hearts(store.workouts()).transformWhile { emit(it); it.unread > 0 }.toList() }
        assertEquals(listOf(25, 15, 5, 0), said.map(Hearts::unread))
        assertEquals(listOf(0, 10, 20, 25), said.map { it.of.size })
    }

    private companion object {
        const val DAY = 86_400L
        const val RUN = 1_797_800_000L
        const val RIDE = RUN + DAY
        const val STRENGTH = 308
    }
}
