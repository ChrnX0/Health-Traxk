package club.touchtech.openmemeband.ui.overview

import club.touchtech.openmemeband.health.ExternalKinds
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.Training.Vo2Rating
import club.touchtech.openmemeband.protocol.data.ExternalDays
import club.touchtech.openmemeband.protocol.discovery.Estimate
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.Known
import club.touchtech.openmemeband.protocol.overview.Newest
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.protocol.overview.NumberView
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Place
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.today.Period
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the drawings of the general health are made of, and where a tap on each of its numbers leads. */
class OverviewPartsTest {
    private val now = today.toEpochDay()

    /** The number [key] with a value for each of so many days [back]. */
    private fun number(key: String, days: Map<Int, Double>, source: String? = null, app: String? = source): NumberView {
        val kind = kind(key)
        val readings = days.map { (back, value) -> Reading(now - back, value) }.sortedBy { it.day }
        return area(kind.area, Known(kind, source, readings, readings.last().let { Newest(it.day * 86_400, it.day, it.value, app) })).numbers.single()
    }

    private fun every(days: IntRange, value: (Int) -> Double) = days.associateWith(value)

    // ------------------------------------------------------------ Day by day

    @Test
    fun `the days are those of the four weeks, after the four before them where there are any`() {
        val begun = DayPlot.of(number("resting_hr", every(0..20) { 55.0 }), now)
        assertEquals(listOf(28, 0), listOf(begun.slots, begun.began))
        assertEquals(now - 27, begun.first)
        assertEquals("today is the last of them", (7..27).toSet(), begun.days.keys)

        val long = DayPlot.of(number("resting_hr", every(0..40) { 55.0 }), now)
        assertEquals(listOf(56, 28), listOf(long.slots, long.began))
        assertEquals(now - 55, long.first)
        assertEquals((15..55).toSet(), long.days.keys)
        assertEquals("one day before is enough", 56, DayPlot.of(number("resting_hr", every(0..28) { 55.0 }), now).slots)
        assertEquals(28, DayPlot.of(number("resting_hr", every(0..27) { 55.0 }), now).slots)
    }

    @Test
    fun `a day that isn't over is not drawn among whole ones`() {
        val steps = DayPlot.of(number("steps", every(0..60) { 8_000.0 + it }), now)
        assertEquals("yesterday is the last", now - 56, steps.first)
        assertEquals((0..55).toSet(), steps.days.keys)
        assertEquals(8_001.0, steps.days.getValue(55), 0.0)
    }

    @Test
    fun `what adds up over a day stands on none, and all else fills the height`() {
        val steps = DayPlot.of(number("steps", every(1..28) { 6_000.0 + 100 * it }), now)
        assertEquals(0.0, steps.low, 0.0)
        assertEquals(8_800.0, steps.high, 0.0)
        assertEquals(0.5f, steps.down(4_400.0), 1e-6f)
        val pulse = DayPlot.of(number("resting_hr", every(0..27) { 50.0 + it % 10 }), now)
        assertTrue("no room is spent on a pulse of none", pulse.low > 40)
        // None at all on every day has a height too.
        val none = DayPlot.of(number("alerts", mapOf(3 to 0.0, 5 to 0.0)), now)
        assertEquals(1f, none.down(0.0), 0f)
    }

    @Test
    fun `the line is the average that is told, and there is none of what is told by its last day or counted`() {
        val sleep = number("sleep", every(0..40) { if (it < 28) 400.0 + it % 3 * 30 else 300.0 })
        assertEquals(sleep.value!!, DayPlot.of(sleep, now).average!!, 0.0)
        assertEquals(28 until 56, DayPlot.of(sleep, now).averaged)
        // Half past eleven, and a quarter past midnight on every third night: as they are drawn, the second is over 24 hours.
        val bedtime = DayPlot.of(number("bedtime", every(0..27) { if (it % 3 == 0) 15.0 else 1_410.0 }), now)
        assertEquals(1_410.0 + 45.0 * 10 / 28, bedtime.average!!, 1e-9)
        assertEquals(setOf(1_410.0, 1_455.0), bedtime.days.values.toSet())
        // Ten to midnight on most nights and half past on the others: on average past midnight, which the clock tells as a few minutes and the drawing doesn't.
        val late = number("bedtime", every(0..27) { if (it % 2 == 0 || it == 1) 1_430.0 else 30.0 })
        assertEquals(1_430.0 + 40.0 * 13 / 28 - 1_440, late.value!!, 1e-9)
        assertEquals(1_430.0 + 40.0 * 13 / 28, DayPlot.of(late, now).average!!, 1e-9)
        assertNull(DayPlot.of(number("weight", every(0..20) { 80.0 }), now).average)
        assertNull(DayPlot.of(number("symptoms", every(1..5) { 1.0 }), now).average)
        assertNull("one day is its own average", DayPlot.of(number("sleep", mapOf(2 to 400.0, 40 to 420.0)), now).average)
    }

    @Test
    fun `the average of the pressure lies over the days that it is of`() {
        val days = every(0..40) { 128.0 }
        val plot = DayPlot.of(number("systolic", days), now, over = now - 7..now - 1)
        assertEquals(48..54, plot.averaged)
        assertEquals("never outside the four weeks", 28..54, DayPlot.of(number("systolic", days), now, over = now - 50..now - 1).averaged)
    }

    @Test
    fun `what is recommended is drawn where it is near, and leaves the days their height where it is not`() {
        val near = DayPlot.of(number("sleep", every(0..27) { 380.0 + it % 5 * 10 }), now, limit = 420.0)
        assertEquals(420.0, near.limit!!, 0.0)
        assertTrue(near.down(420.0) in 0f..1f)
        assertNull(DayPlot.of(number("sleep", every(0..27) { 200.0 + it % 2 }), now, limit = 420.0).limit)
        val short = DayPlot.of(number("cpap_use", every(0..27) { 130.0 }), now, limit = 240.0)
        assertEquals("bars leave room for it", 240.0, short.high, 0.0)
        assertNull(DayPlot.of(number("cpap_use", every(0..27) { 110.0 }), now, limit = 240.0).limit)
        val pressure = DayPlot.of(number("systolic", every(0..27) { 118.0 + it % 5 }), now, limit = 130.0)
        assertEquals(130.0, pressure.limit!!, 0.0)
        assertTrue(pressure.down(130.0) in 0f..1f)
        assertNull("a pressure far under it", DayPlot.of(number("systolic", every(0..27) { 95.0 + it % 2 }), now, limit = 130.0).limit)
    }

    @Test
    fun `every day of every number lies inside its drawing`() {
        val random = Random(7)
        for (kind in kinds) repeat(20) {
            val middle = random.nextDouble(0.0, 1_439.0)
            val days = (0..55).filter { random.nextInt(3) > 0 }.associateWith { (middle + random.nextDouble(-60.0, 60.0)).coerceIn(0.0, 1_439.0) }.ifEmpty { mapOf(1 to middle) }
            val view = area(kind.area, Known(kind, null, days.map { (back, value) -> Reading(now - back, value) }.sortedBy { it.day }, null)).numbers.singleOrNull() ?: return@repeat
            val plot = DayPlot.of(view, now, limit = (middle + random.nextDouble(-200.0, 200.0)).coerceAtLeast(0.0))
            assertTrue("${kind.key} ${plot.slots} ${plot.days.keys}", plot.days.keys.all { it in 0 until plot.slots })
            val drawn = plot.days.values + listOfNotNull(plot.average, plot.limit)
            assertTrue("${kind.key} $drawn between ${plot.low} and ${plot.high}", drawn.all { plot.down(it) in -1e-6f..1 + 1e-6f })
        }
    }

    @Test
    fun `whatever is a sum over the day is drawn as one`() {
        val others = ExternalKinds.ALL.filter { it.day == ExternalDays.Rule.TOTAL }.map { it.numbers.first().first.key }
        val own = listOf("bright_light", "cpap_use", "steps", "active", "standing", "movement", "effort", "exercise", "protein", "carbs")
        val counted = kinds.filter { it.told == NumberKind.Told.DAYS }.map { it.key }
        assertEquals((others + own + counted).toSortedSet(), kinds.filter { it.addsUp }.map { it.key }.toSortedSet())
    }

    @Test
    fun `there is a line of weeks where more than one is known, and none of what is only counted`() {
        assertTrue(number("sleep", every(0..20) { 400.0 }).hasLine)
        assertEquals("a single week", false, number("sleep", every(0..5) { 400.0 }).hasLine)
        assertEquals("only counted", false, number("symptoms", every(1..40) { 1.0 }).hasLine)
        assertEquals("eight weeks, the last one last", listOf(null, null, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0), number("sleep", every(0..41) { 1.0 }).weeks)
    }

    // ------------------------------------------------------------ What is recommended

    @Test
    fun `the line of a limit is drawn where it is one to stay near, and that of a warning only once it is passed`() {
        val none = area(HealthArea.HEART, known("resting_hr", 60.0, 27))
        assertNull(none.limit(HealthNumbers.RESTING_HR))
        val fast = area(HealthArea.HEART, known("resting_hr", 104.0, 27))
        assertEquals(100.0, fast.limit(HealthNumbers.RESTING_HR)!!, 0.0)
        assertNull("none of the other numbers there", fast.limit(kind("hrv")))
        assertNull(area(HealthArea.BREATHING, known("spo2", 96.0, 27)).limit(HealthNumbers.SPO2))
        assertEquals(90.0, area(HealthArea.BREATHING, known("spo2", 87.0, 27)).limit(HealthNumbers.SPO2)!!, 0.0)
        val any = area(HealthArea.SLEEP)
        assertEquals(listOf(420.0, 130.0, 80.0, 240.0), listOf("sleep", "systolic", "diastolic", "cpap_use").map { any.limit(kind(it)) })
        assertTrue((kinds.map { it.key } - setOf("sleep", "systolic", "diastolic", "cpap_use")).all { key -> any.limit(kinds.first { it.key == key }) == null })
    }

    @Test
    fun `the way to what is recommended ends where nobody needs more, and what is there lies before or past the goal as it is said`() {
        fun way(standing: Standing) = standing.way!!.let { listOf(it.at, it.goal) }
        assertEquals(listOf(0.5f, 0.5f), way(Standing.Sleep(Estimate(420.0, 410.0, 430.0, 26), Place.MET)))
        assertEquals("three hours are at the very start", 0f, way(Standing.Sleep(Estimate(180.0, 170.0, 190.0, 26), Place.MISSED)).first(), 0f)
        assertEquals("and eleven at the end", 1f, way(Standing.Sleep(Estimate(660.0, 650.0, 670.0, 26), Place.MET)).first(), 0f)
        assertEquals(listOf(0.25f, 0.5f), way(Standing.Activity(75, 4, Place.MISSED)))
        assertEquals(listOf(1f, 0.5f), way(Standing.Activity(900, 4, Place.MET)))
        assertEquals(listOf(0.375f, 0.5f), way(Standing.Strength(1.5, 4, Place.MISSED)))
        assertEquals(listOf(0.5f, 0.7f), way(Standing.Cpap(15, 30, 0, Place.MISSED)))
        assertEquals("of the nights there are, not of a month", listOf(0.6f, 0.7f), way(Standing.Cpap(12, 20, 2, Place.UNKNOWN)))
        assertNull(Standing.RestingHr(Estimate(104.0, 102.0, 106.0, 26)).way)
        assertNull(Standing.Oxygen(Estimate(88.0, 87.0, 89.0, 26)).way)
        assertNull("none that counts", pressure(Place.UNKNOWN, emptyList()).way)
    }

    @Test
    fun `a pressure goes by whichever of its two is worse, up to the limit`() {
        fun at(systolic: Double, diastolic: Double) = pressure(Place.MET, readings(4, systolic, diastolic)).way!!
        val limit = at(HomePressure.SYSTOLIC_LIMIT.toDouble(), 60.0)
        assertTrue(limit.upTo)
        assertEquals(limit.goal, limit.at, 1e-6f)
        assertEquals("the lower one counts as much", limit.at, at(110.0, HomePressure.DIASTOLIC_LIMIT.toDouble()).at, 1e-6f)
        assertTrue(at(118.0, 74.0).at < limit.goal)
        assertTrue(at(118.0, 86.0).at > limit.goal)
    }

    // ------------------------------------------------------------ The class of a VO₂ max

    @Test
    fun `a VO2 max is rated among people of the age that the user had on its day`() {
        val birthday = today.minusYears(40).minusDays(5)
        fun rating(value: Double, back: Int, profile: UserProfile? = UserProfile(178, 78f, birthday, 1, 8_000, 400)): Vo2Rating? {
            val overview = Overview.of(now, listOf(Known(HealthNumbers.VO2, null, listOf(Reading(now - back, value)), Newest((now - back) * 86_400, now - back, value))), emptyList(), emptyList(), emptyList())
            return OverviewViewModel.State(overview, NightHistory(emptyMap(), emptyList(), emptyMap(), emptyList()), profile).vo2
        }
        val classes = (20..70).associateWith { rating(it.toDouble(), 1) }
        assertEquals("every class is reached", Vo2Rating.entries.toSet(), classes.values.toSet())
        // Six days ago the user was 39.
        val moved = (20..70).filter { rating(it.toDouble(), 6) != classes[it] }
        assertTrue("$moved", moved.isNotEmpty() && moved.all { rating(it.toDouble(), 6)!! < classes.getValue(it)!! })
        assertNull("not without knowing who it is of", rating(44.0, 1, profile = null))
        assertNull(OverviewViewModel.State(Overview.of(now, emptyList(), emptyList(), emptyList(), emptyList()), NightHistory(emptyMap(), emptyList(), emptyMap(), emptyList())).vo2)
    }

    // ------------------------------------------------------------ Pages

    @Test
    fun `each number opens the page that has all of it, of the last month or of a day`() {
        val day = today.minusDays(3)
        fun month(metric: Metric) = Route.MetricDetail(metric, period = Period.MONTH) to Route.MetricDetail(metric, day)
        fun same(route: Route) = route to route
        val sleep = Route.Sleep(period = Period.MONTH) to Route.Sleep(day)
        val light = Route.LightMovement() to Route.LightMovement(day)
        val none = null to null
        val wanted: Map<String, Pair<Route?, Route?>> = mapOf(
            "sleep" to sleep, "deep" to sleep, "rem" to sleep, "awake" to sleep, "bedtime" to sleep, "bedtime_off" to sleep, "rating" to sleep, "sleep_score" to sleep,
            "until_asleep" to sleep, "moves" to sleep, "evening_light" to light, "night_light" to light, "bright_light" to light,
            "resting_hr" to month(Metric.HEART_RATE), "night_low" to month(Metric.HEART_RATE), "heart_rate" to month(Metric.HEART_RATE), "alerts" to month(Metric.HEART_RATE),
            "hrv" to sleep, "systolic" to same(Route.OtherAppMetric("pressure")), "diastolic" to same(Route.OtherAppMetric("pressure")),
            "spo2" to month(Metric.SPO2), "spo2_alerts" to month(Metric.SPO2), "breathing" to sleep,
            // A night goes by the evening it began.
            "cpap_use" to (Route.Cpap to Route.CpapNight(day.minusDays(1))), "cpap_events" to (Route.Cpap to Route.CpapNight(day.minusDays(1))),
            "steps" to month(Metric.STEPS), "distance" to month(Metric.STEPS), "standing" to month(Metric.STEPS), "active_kcal" to month(Metric.CALORIES),
            "active" to (Route.ActiveMinutes() to Route.ActiveMinutes(day)), "movement" to light, "vo2" to same(Route.Vo2Max), "walk6" to same(Route.WalkTest), "balance_open" to same(Route.BalanceTest), "balance_closed" to same(Route.BalanceTest), "chair5" to same(Route.ChairTest), "stand_rise" to same(Route.StandTest), "exercise" to same(Route.TrainingWeeks()),
            "weight" to same(Route.OtherAppMetric("weight")), "height" to same(Route.SettingsSub(SettingsPage.PROFILE)), "body_fat" to same(Route.OtherAppMetric("body_fat")), "bmr" to same(Route.Omron(OmronModel.SCALE)),
            "lean_mass" to same(Route.OtherAppMetric("weight")),
            "stress" to month(Metric.STRESS), "stress_alerts" to month(Metric.STRESS), "energy" to sleep, "mood" to same(Route.TraxkBand), "symptoms" to same(Route.Symptoms),
            "mindfulness" to same(Route.Breathing), "effort" to none, "readiness" to none, "protein" to none, "carbs" to none,
        )
        val own = HealthNumbers.ALL.associate { kind ->
            val view = number(kind.key, mapOf(1 to 20.0, 3 to 20.0, 9 to 20.0), app = if (kind.key in setOf("weight", "body_fat", "systolic", "diastolic", "bmr")) "omron:scale" else null)
            kind.key to (view.page() to view.page(day))
        }
        // What only other apps measure has no page of the band.
        val others = own.keys - wanted.keys
        assertEquals("", others.filter { own.getValue(it) != none }.joinToString())
        assertEquals("", others.filter { key -> ExternalKinds.ALL.none { of -> of.numbers.any { it.first.key == key } } }.joinToString())
        assertEquals(wanted.toList().sortedBy { it.first }.joinToString("\n"), own.filterKeys { it in wanted }.toList().sortedBy { it.first }.joinToString("\n"))
    }

    @Test
    fun `a weight that was only typed opens the profile, where it can be changed`() {
        assertEquals(Route.SettingsSub(SettingsPage.PROFILE), number("weight", mapOf(4 to 80.0)).page())
        assertEquals("one that was weighed too", Route.OtherAppMetric("weight"), number("weight", mapOf(4 to 80.0, 9 to 81.0)).page())
        assertEquals(Route.OtherAppMetric("weight"), number("weight", mapOf(4 to 80.0), app = "com.watch").page())
        assertEquals("of long ago, too", Route.SettingsSub(SettingsPage.PROFILE), known("weight", 80.0, 1, before = 90).page())
        assertEquals("nothing here measures a height", Route.SettingsSub(SettingsPage.PROFILE), number("height", mapOf(4 to 178.0, 9 to 177.0)).page())
        assertEquals(Route.OtherAppMetric("height"), number("height", mapOf(4 to 178.0), source = "com.watch").page())
    }

    @Test
    fun `what another app measured opens the page of its kind, whatever it is`() {
        for (of in ExternalKinds.ALL) for ((kind, _) in of.numbers) {
            val days = listOf(Reading(now - 1, 1.0))
            val view = area(kind.area, Known(kind, "com.watch", days, Newest(1, now - 1, 1.0, "com.watch"))).numbers.single()
            assertEquals(kind.key, Route.OtherAppMetric(of.key), view.page())
            assertEquals(kind.key, Route.OtherAppMetric(of.key), view.page(LocalDate.now()))
        }
        assertEquals("the protein is one of the meal", Route.OtherAppMetric("food"), known("protein", 80.0, 9, "com.watch").page())
    }

    @Test
    fun `an old record opens the day that it is of`() {
        assertEquals(Route.Sleep(today.minusDays(75)), known("sleep", 400.0, 1, before = 75).page())
        assertEquals(Route.CpapNight(today.minusDays(76)), known("cpap_use", 400.0, 1, before = 75).page())
    }

    @Test
    fun `an area names further pages once each, and none that one of its cards opens`() {
        for (area in HealthArea.entries) {
            val all = linksOf(area, emptySet())
            assertTrue("$area", all.isNotEmpty())
            assertEquals("$area", all.size, all.map { it.route }.toSet().size)
            assertEquals("$area", all.size, all.map { it.title }.toSet().size)
            assertTrue("$area", all.none { it.route is Route.HealthArea })
            assertEquals("$area", all.drop(1).map { it.route }, linksOf(area, setOf(all.first().route)).map { it.route })
        }
        // As the page gives them: the card of the sleep opens the month already.
        assertTrue(linksOf(HealthArea.SLEEP, setOf(number("sleep", mapOf(1 to 400.0)).page()!!)).none { it.route is Route.Sleep })
        assertTrue(linksOf(HealthArea.PRESSURE, setOf(number("systolic", mapOf(1 to 120.0)).page()!!)).none { it.route == Route.OtherAppMetric("pressure") })
    }

    private fun assertEquals(message: String, expected: Boolean, actual: Boolean) = assertEquals(message, expected as Any, actual as Any)
}
