package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.ScaleTrend
import club.touchtech.openmemeband.protocol.discovery.DayNumbers
import club.touchtech.openmemeband.protocol.discovery.Estimate
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.discovery.NightSentinel
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.overview.AreaView.State
import club.touchtech.openmemeband.protocol.overview.Overview.Headline
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** All of a person's numbers on one page: which source speaks, what each area says and why, and how often it says what isn't there. */
class OverviewTest {
    private val today = 20_000L
    private val watch = "com.watch"

    /** Never the same two days in a row. */
    private fun wobble(i: Int, most: Int) = i * 37 % (2 * most + 1) - most

    /** A number on each of the days so many [back], and what it is there. */
    private fun known(key: String, back: IntRange = 0..55, source: String? = null, value: (Int) -> Number): Known {
        val days = back.map { Reading(today - it, value(it).toDouble()) }.reversed()
        return Known(kind(key), source, days, days.lastOrNull()?.let { Newest(it.day * 86_400, it.day, it.value) })
    }

    private fun kind(key: String) = HealthNumbers.of(key, HealthArea.FOOD)
    private fun of(vararg known: Known) = Overview.of(today, known.toList())
    private fun Overview.area(area: HealthArea) = areas.single { it.area == area }
    private fun given(key: String, by: Double, answer: Answer = if (by > 0) Answer.HIGHER else Answer.LOWER, source: String? = null) =
        Change(kind(key), source, answer, Estimate(by, by - 1, by + 1, 28), 2.0)

    @Test
    fun `without a number every area is there, and all are missing`() {
        val nothing = of()
        assertEquals(HealthArea.entries, nothing.areas.map { it.area })
        assertTrue(nothing.areas.all { it.state == State.MISSING && it.lead == null && it.old.isEmpty() })
        assertEquals(Headline.NOTHING, nothing.headline)
        assertTrue(nothing.known.isEmpty() && nothing.changes.isEmpty() && nothing.standings.isEmpty())
    }

    @Test
    fun `a number older than four weeks says nothing of now, but the page knows of when it was`() {
        val old = of(known("glucose", 40..50) { 90 + it }, Known(kind("weight"), null, emptyList(), Newest(0, today - 400, 80.0)))
        fun Overview.last(area: HealthArea) = area(area).let { of -> of.state to of.old.map { Triple(it.kind.key, it.newest?.day, it.newest?.value) } }
        assertEquals(State.MISSING to listOf(Triple("glucose", today - 40, 130.0)), old.last(HealthArea.METABOLISM))
        assertEquals(State.MISSING to listOf(Triple("weight", today - 400, 80.0)), old.last(HealthArea.BODY))
        assertEquals(Headline.NOTHING, old.headline)
        val recent = of(known("glucose", 27..50) { 90 }).area(HealthArea.METABOLISM)
        assertEquals(1 to 0, recent.numbers.single().known to recent.old.size)
    }

    @Test
    fun `of what nobody told lately the last one counts, whoever told it, beside what there is`() {
        fun old(key: String, back: Int, source: String?) = Known(kind(key), source, emptyList(), Newest((today - back) * 86_400, today - back, back.toDouble()))
        val body = of(
            old("bone_mass", 90, watch), old("body_fat", 60, watch), old("body_fat", 50, null), old("body_fat", 70, "com.ring"), Known(kind("bmr"), null, emptyList(), null),
            known("weight", 3..3) { 80 }, old("weight", 45, watch),
        ).area(HealthArea.BODY)
        assertEquals(listOf("weight"), body.numbers.map { it.kind.key })
        assertEquals(listOf(Triple("body_fat", null, 50.0), Triple("bone_mass", watch, 90.0)), body.old.map { Triple(it.kind.key, it.source, it.newest?.value) }, "in the order of the page")
        assertTrue(of(known("symptoms", 40..41) { 1 }).area(HealthArea.MIND).old.isEmpty(), "none lately is nothing that lacks")
    }

    @Test
    fun `what began today is a beginning, and nothing that is missing`() {
        val begun = of(known("steps", 0..0) { 3_000 })
        val movement = begun.area(HealthArea.MOVEMENT)
        assertEquals(State.LEARNING to emptyList(), movement.state to movement.numbers, "the day isn't over, so it has no steps to tell of yet")
        assertEquals(listOf("steps" to 3_000.0), movement.old.map { it.kind.key to it.newest?.value })
        assertEquals(Headline.LEARNING to 1, begun.headline to begun.known.size)
        fun last(back: Int) = of(Known(kind("weight"), null, emptyList(), Newest(0, today - back, 80.0))).area(HealthArea.BODY).state
        assertEquals(State.LEARNING to State.MISSING, last(27) to last(28))
    }

    @Test
    fun `the first numbers are few, and with a week of them the area stands`() {
        assertEquals(State.LEARNING, of(known("glucose", 1..6) { 90 }).area(HealthArea.METABOLISM).state)
        assertEquals(Headline.LEARNING, of(known("glucose", 1..6) { 90 }).headline)
        val week = of(known("glucose", 1..7) { 90 })
        assertEquals(State.STEADY, week.area(HealthArea.METABOLISM).state)
        assertEquals(Headline.CALM, week.headline)
        assertEquals(1, week.known.size)
    }

    @Test
    fun `while most areas have only begun nothing is said of the whole`() {
        fun headline(vararg begun: String) = Overview.of(today, listOf(known("glucose", 1..7) { 90 }) + begun.map { key -> known(key, 1..2) { 30 } }).headline
        assertEquals(Headline.CALM, headline("stress"))
        assertEquals(Headline.LEARNING, headline("stress", "steps"), "one that stands doesn't speak for the others")
        val short = Overview.of(today, listOf("stress", "steps").map { key -> known(key, 1..2) { 30 } }, standings = listOf(Standing.Cpap(0, 30, 0, Place.MISSED)))
        assertEquals(Headline.ATTENTION, short.headline, "what is surely wrong is said all the same")
    }

    @Test
    fun `a stage of the sleep is told for the length of the night, as it was compared`() {
        fun of(measure: Habits.Measure) = Change.of(Habits.Difference(measure, Answer.LOWER, 70.0, 90.0, Estimate(-20.0, -30.0, -10.0, 28)))
        assertEquals(listOf(Habits.Measure.DEEP, Habits.Measure.REM), Habits.Measure.entries.filter { of(it).forLength })
        assertEquals(Change(kind("rem"), null, Answer.LOWER, Estimate(-20.0, -30.0, -10.0, 28), 10.0, forLength = true), of(Habits.Measure.REM))
        val days = Overview.of(today, listOf(known("deep", source = watch) { 60 + if (it < 28) 30 else 0 })).changes.single()
        assertFalse(days.forLength, "another app's days are held against each other as they are")
    }

    @Test
    fun `the HRV that another app tells goes by a tenth of what one had, as that of the band does`() {
        fun change(usual: Int, less: Double) =
            of(known("hrv", source = watch) { usual * (1 + wobble(it, 5) / 100.0) * if (it < 28) 1 - less else 1.0 }).changes.single()
        for (usual in listOf(20, 100)) {
            val told = change(usual, less = 0.15)
            assertEquals(Answer.LOWER, told.answer, "$told")
            assertEquals(usual / 10.0, told.noticeable, usual / 500.0)
            assertEquals(Answer.ALIKE, change(usual, less = 0.04).answer, "of $usual")
            val night = Change.of(Habits.Difference(Habits.Measure.HRV, Answer.LOWER, usual * 0.85, usual.toDouble(), Estimate(-usual * 0.15, -usual * 0.2, -usual * 0.1, 28)))
            assertEquals(usual / 10.0 to 1.5, night.noticeable to night.weight)
        }
    }

    @Test
    fun `the sleep is held against seven hours`() {
        fun sleep(minutes: Int) = of(known("sleep") { minutes + wobble(it, 20) }).area(HealthArea.SLEEP)
        assertEquals(State.ATTENTION, sleep(380).state)
        assertEquals(State.STEADY, sleep(415).state)
        assertEquals(State.RECOMMENDED, sleep(450).state)
        val short = sleep(380)
        val limit = (short.reasons.single() as Reason.Limit).standing as Standing.Sleep
        assertEquals(Place.MISSED to short.numbers.single().average, limit.place to limit.average)
        assertEquals("sleep", short.lead?.kind?.key)
        assertEquals(Headline.ATTENTION, of(known("sleep") { 380 }).headline)
    }

    @Test
    fun `a number that changed is told, and shown for its area`() {
        val moved = of(
            known("steps") { 7_000 + 50 * wobble(it, 20) + if (it <= 28) 1_500 else 0 },
            known("floors") { 10 + 0.1 * wobble(it, 10) + if (it <= 28) 8 else 0 },
            known("active") { 40 + 0.1 * wobble(it, 20) },
            known("stress") { 30 + 0.1 * wobble(it, 20) },
        )
        val area = moved.area(HealthArea.MOVEMENT)
        assertEquals(State.CHANGED, area.state)
        // Twice as far off as the steps, and yet it is the steps that say how somebody moves.
        val (steps, floors) = area.reasons.map { (it as Reason.Changed).change }
        assertEquals(listOf("steps" to Answer.HIGHER, "floors" to Answer.HIGHER), listOf(steps, floors).map { it.kind.key to it.answer })
        assertTrue(floors.weight > 1.5 * steps.weight)
        assertEquals("steps", area.lead?.kind?.key)
        assertEquals(1_500.0, steps.by.value, 200.0)
        assertEquals(listOf("steps", "active", "floors"), area.numbers.map { it.kind.key })
        assertEquals(State.STEADY, moved.area(HealthArea.RECOVERY).state)
        assertEquals(Headline.CALM, moved.headline, "a change is no reason to worry")
        assertEquals(listOf("steps", "floors", "active", "stress"), moved.changes.map { it.kind.key }, "those that changed before those that didn't")
        assertEquals(Answer.ALIKE, moved.changes.last().answer)
    }

    @Test
    fun `the area of the furthest change comes first, with all that changed in it together`() {
        val moved = Overview.of(
            today, listOf(known("sleep") { 450 }, known("deep") { 80 }, known("resting_hr") { 60 }, known("hrv") { 50 }),
            given = listOf(given("sleep", 31.0), given("deep", 11.0), given("resting_hr", 2.1), given("hrv", 40.0)),
        )
        val weights = moved.changes.associate { it.kind.key to it.weight }
        assertTrue(weights.getValue("hrv") > weights.getValue("sleep") && weights.getValue("sleep") > weights.getValue("resting_hr"), "$weights")
        assertEquals(listOf("resting_hr", "hrv", "sleep", "deep"), moved.changes.map { it.kind.key })
    }

    @Test
    fun `what surely changed comes before what only looks like it`() {
        // Further off than the glucose, and so far apart from day to day that it may be nothing.
        val steps = known("steps") { 7_000 + 700 * wobble(it, 20) + if (it <= 28) 4_000 else 0 }
        val moved = of(steps, known("glucose") { 100 + 0.1 * wobble(it, 20) + if (it <= 28) 12 else 0 })
        assertEquals(listOf("glucose" to Answer.HIGHER, "steps" to Answer.UNKNOWN), moved.changes.map { it.kind.key to it.answer })
        assertTrue(moved.changes[1].weight > moved.changes[0].weight)
    }

    @Test
    fun `today's total isn't known before the day is over`() {
        val steps = of(known("steps") { if (it == 0) 100 else 8_000 }).area(HealthArea.MOVEMENT).numbers.single()
        assertEquals(8_000.0, steps.value)
        assertEquals(27 to 27, steps.known to steps.wanted)
        assertEquals(100.0, steps.newest?.value)
        assertTrue(steps.days.none { it.day == today } && steps.days.size == 55 && steps.weeks.last() == 8_000.0)
        assertEquals(27, steps.change?.by?.nights, "nor when it is held against earlier days")
    }

    @Test
    fun `the own device speaks from ten days on, however many another app has`() {
        fun lead(own: Int, theirs: Int) = of(known("steps", 1..own) { 5_000 }, known("steps", 1..theirs, watch) { 6_000 }).area(HealthArea.MOVEMENT).numbers.single()
        assertNull(lead(own = 10, theirs = 27).source)
        assertEquals(watch, lead(own = 9, theirs = 27).source)
        assertNull(lead(own = 9, theirs = 9).source, "of two alike the own one")
        val told = lead(own = 10, theirs = 27)
        assertEquals(listOf(watch to 6_000.0), told.others.map { it.source to it.value })
        assertEquals(27, told.others.single().known)
        assertTrue(lead(own = 9, theirs = 27).others.single().source == null)
        val steps = { source: String?, newest: Long -> known("steps", 1..9, source) { 5_000 }.copy(newest = Newest(newest, today, 5_000.0)) }
        assertNull(of(steps(watch, 9), steps(null, 1)).area(HealthArea.MOVEMENT).numbers.single().source, "in whatever order they come")
        assertEquals("com.ring", of(steps(watch, 1), steps("com.ring", 2)).area(HealthArea.MOVEMENT).numbers.single().source, "of two others the newest")
        // Days older than the four weeks don't make a source the better one.
        val stopped = of(known("steps", 25..55) { 5_000 }, known("steps", 1..8, watch) { 6_000 }).area(HealthArea.MOVEMENT).numbers.single()
        assertEquals(watch, stopped.source)
    }

    @Test
    fun `a source with nothing in the four weeks isn't shown beside another, and one alone in them has no other`() {
        val steps = of(known("steps", 1..20) { 5_000 }, known("steps", 30..50, watch) { 6_000 }).area(HealthArea.MOVEMENT).numbers.single()
        assertTrue(steps.others.isEmpty())
    }

    @Test
    fun `the nights go by the account that the page of the sleep has, and another app's by that of the days`() {
        fun nights(source: String?) = known("resting_hr", source = source) { 60 + 0.1 * wobble(it, 10) + if (it < 28) 5 else 0 }
        val own = Overview.of(today, listOf(nights(null)), given = listOf(given("resting_hr", 4.0)))
        assertEquals(4.0, own.area(HealthArea.HEART).numbers.single().change?.by?.value)
        assertNull(of(nights(null)).area(HealthArea.HEART).numbers.single().change, "where that account says nothing, nothing is said")
        val theirs = Overview.of(today, listOf(nights(watch)), given = listOf(given("resting_hr", 4.0)))
        assertEquals(5.0, theirs.area(HealthArea.HEART).numbers.single().change!!.by.value, 0.3)
        assertEquals(watch, theirs.changes.single().source)
        val bed = known("bedtime", source = watch) { if (it < 28) 60 else 23 * 60 }
        assertNull(of(bed).area(HealthArea.SLEEP).numbers.single().change, "an hour of the clock isn't more or less")
    }

    @Test
    fun `the weight changes when the page of the scale says so`() {
        fun trend(kilos: (Int) -> Double) = ScaleTrend.days((0..90 step 3).map { ScaleTrend.Reading(LocalDate.ofEpochDay(today - it).atTime(LocalTime.of(7, 0)), kilos(it)) })
        fun change(kilos: (Int) -> Double) = ScaleTrend.change(trend(kilos), LocalDate.ofEpochDay(today), ScaleTrend.WEEKS)!!
        val weight = known("weight", 0..55) { 80 + it / 14.0 }
        val less = change { 80 + it / 14.0 }
        val told = Overview.of(today, listOf(weight), given = listOf(Change.ofWeight(less, null))).area(HealthArea.BODY)
        assertEquals(State.CHANGED to Answer.LOWER, told.state to told.numbers.single().change?.answer)
        assertEquals(less.by, told.numbers.single().change?.by?.value)
        assertEquals(80.0, told.lead?.value, "the last weight, not an average")
        assertTrue(told.numbers.single().change!!.by.high < 0)
        assertEquals(ScaleTrend.weightMargin(less), Change.ofWeight(less, null).by.let { it.high - it.value }, 1e-9)
        assertEquals(ScaleTrend.weightMargin(less), Change.ofWeight(less, null).by.let { it.value - it.low }, 1e-9)
        val both = Overview.of(today, listOf(weight, weight.copy(source = watch)), given = listOf(Change.ofWeight(less, null), Change.ofWeight(less, watch)))
        assertNull(both.area(HealthArea.BODY).numbers.single().others.single().change, "what another source tells of the same is told once")
        assertEquals(1, both.changes.size)
        val same = Change.ofWeight(change { 80.0 }, null)
        assertEquals(Answer.UNKNOWN to 0.0, same.answer to same.weight)
        assertEquals(State.STEADY, Overview.of(today, listOf(weight), given = listOf(same)).area(HealthArea.BODY).state)
        assertEquals(State.LEARNING, of(weight).area(HealthArea.BODY).state, "weighings alone don't tell")
        assertEquals(HealthNumbers.BODY_FAT to watch, Change.ofFat(less, watch).let { it.kind to it.source })
    }

    @Test
    fun `what can't wait comes before a limit, that before a change, and that before what is well`() {
        val pressure = Urgent.pressure(1_000, 190.0, 100.0, null, now = 1_000)!!
        val cpap = Standing.Cpap(10, 30, 0, Place.MISSED)
        val fine = Standing.Cpap(30, 30, 0, Place.MET)
        val oxygen = known("spo2") { 96 }
        val changed = listOf(given("spo2", -2.0))
        fun breathing(given: List<Change>, vararg standings: Standing) =
            Overview.of(today, listOf(oxygen), given, standings.toList()).area(HealthArea.BREATHING)
        val all = breathing(changed, fine, cpap)
        assertEquals(State.ATTENTION, all.state)
        assertEquals(listOf(Reason.Limit(cpap), Reason.Changed(changed.single()), Reason.Limit(fine)), all.reasons)
        assertEquals(State.CHANGED, breathing(changed, fine).state)
        assertEquals(State.RECOMMENDED, breathing(emptyList(), fine).state)
        assertEquals(State.STEADY, breathing(emptyList(), Standing.Cpap(1, 5, 0, Place.UNKNOWN)).state)
        val now = Overview.of(today, listOf(known("systolic") { 120 }), standings = emptyList(), urgent = listOf(pressure))
        assertEquals(State.ATTENTION to Reason.Now(pressure), now.area(HealthArea.PRESSURE).let { it.state to it.reasons.first() })
        assertEquals("systolic", now.area(HealthArea.PRESSURE).lead?.kind?.key)
        val high = Standing.Pressure(HomePressure.period(emptyList(), LocalDate.ofEpochDay(today)), null, Place.MISSED)
        val worse = Overview.of(today, listOf(known("systolic") { 150 }), standings = listOf(high), urgent = listOf(pressure)).area(HealthArea.PRESSURE)
        assertEquals(listOf(Reason.Now(pressure), Reason.Limit(high)), worse.reasons)
        assertEquals(State.MISSING, now.area(HealthArea.BODY).state)
    }

    @Test
    fun `where the page of a number has its own average, that one is told`() {
        val number = of(known("cpap_events") { if (it % 2 == 0) 2 else 4 }.copy(told = 2.6)).area(HealthArea.BREATHING).numbers.single()
        assertEquals(2.6 to 3.0, number.value to number.average?.value)
        assertEquals(80.0, of(known("weight") { 80 }.copy(told = 70.0)).area(HealthArea.BODY).lead?.value, "it is no average")
    }

    @Test
    fun `the pressure held against the limit is of whoever's numbers are shown`() {
        fun standing(source: String?) = Standing.Pressure(HomePressure.period(emptyList(), LocalDate.ofEpochDay(today)), source, Place.MISSED)
        val both = listOf(known("systolic", 0..20, "com.wife") { 118 }, known("systolic", 0..25, "com.mine") { 141 })
        fun pressure(known: List<Known>, vararg standings: Standing) = Overview.of(today, known, standings = standings.toList()).area(HealthArea.PRESSURE)
        assertEquals(listOf(Reason.Limit(standing("com.mine"))), pressure(both, standing("com.wife"), standing("com.mine")).reasons)
        assertEquals("com.mine", pressure(both).lead?.source)
        assertEquals(State.STEADY, pressure(both, standing("com.wife")).state)
        assertEquals(State.ATTENTION, pressure(emptyList(), standing("com.wife")).state, "with none that counts there is no other")
    }

    @Test
    fun `an alert of the night stands even where nothing else is known`() {
        val alert = NightSentinel.Alert(listOf(NightSentinel.Night(today, 3.5, emptyList())), today)
        val told = Overview.of(today, emptyList(), urgent = listOf(Urgent.Night(alert)))
        assertEquals(State.ATTENTION, told.area(HealthArea.RECOVERY).state)
        assertEquals(Headline.ATTENTION, told.headline)
    }

    @Test
    fun `a limit says something even where the days are few`() {
        fun alone(standing: Standing) = Overview.of(today, emptyList(), standings = listOf(standing)).area(standing.area).state
        assertEquals(State.LEARNING, alone(Standing.Cpap(3, 5, 0, Place.UNKNOWN)))
        assertEquals(State.STEADY, alone(Standing.Activity(140, 2, Place.CLOSE)))
        assertEquals(State.RECOMMENDED, alone(Standing.Activity(150, 2, Place.MET)))
    }

    @Test
    fun `strength decides nothing, for nobody records all of it`() {
        val steps = known("steps") { 8_000 + 50 * wobble(it, 20) }
        fun movement(vararg standings: Standing) = Overview.of(today, listOf(steps), standings = standings.toList()).area(HealthArea.MOVEMENT)
        val little = Standing.Strength(1.0, 4, Place.MISSED)
        assertEquals(State.STEADY, movement(little).state)
        assertEquals(State.STEADY, movement(Standing.Strength(3.0, 4, Place.MET)).state)
        val both = movement(little, Standing.Activity(180, 4, Place.MET))
        assertEquals(State.RECOMMENDED, both.state)
        assertEquals(listOf(Place.MET, Place.MISSED), both.reasons.map { (it as Reason.Limit).standing.place })
    }

    @Test
    fun `the number that a reason is about is the one shown`() {
        val numbers = listOf("sleep", "resting_hr", "spo2", "active", "systolic", "cpap_use", "steps", "night_low").map { key -> known(key) { 90 } }
        val average = Estimate(90.0, 90.0, 90.0, 28)
        val limits = mapOf(
            "active" to Standing.Activity(90, 4, Place.MISSED), "cpap_use" to Standing.Cpap(0, 30, 0, Place.MISSED), "resting_hr" to Standing.RestingHr(average),
        )
        limits.forEach { (key, standing) ->
            assertEquals(key, Overview.of(today, numbers, standings = listOf(standing)).area(standing.area).lead?.kind?.key)
        }
        assertEquals("steps", Overview.of(today, numbers).area(HealthArea.MOVEMENT).lead?.kind?.key)
        val oxygen = Overview.of(today, listOf(known("cpap_use") { 300 }, known("spo2") { 85 })).area(HealthArea.BREATHING)
        assertEquals("spo2" to State.ATTENTION, oxygen.lead?.kind?.key to oxygen.state)
        // The weeks of another number would stand beside the figure of this one.
        val alone = Overview.of(today, listOf(known("spo2") { 96 }), standings = listOf(Standing.Cpap(0, 30, 0, Place.MISSED))).area(HealthArea.BREATHING)
        assertNull(alone.lead)
    }

    @Test
    fun `beside what can't wait stands the same number, or none`() {
        val numbers = listOf("skin_temp", "body_temp", "glucose", "diastolic", "systolic", "readiness", "stress").map { key -> known(key) { 90 } }
        val alert = NightSentinel.Alert(listOf(NightSentinel.Night(today, 3.5, emptyList())), today)
        fun lead(urgent: Urgent, known: List<Known> = numbers) = Overview.of(today, known, urgent = listOf(urgent)).area(urgent.area).lead?.kind?.key
        assertEquals("systolic", lead(Urgent.Pressure(1_000, 190.0, 100.0, null)))
        assertEquals("body_temp", lead(Urgent.Fever(1_000, 38.5, null)))
        assertEquals("glucose", lead(Urgent.Glucose(1_000, 50.0, low = true, null)))
        assertNull(lead(Urgent.Night(alert)), "it is of several signals together")
        assertNull(lead(Urgent.Fever(1_000, 38.5, null), numbers.filter { it.kind.key != "body_temp" }))
    }

    @Test
    fun `an area is told by what decides it, and not by a limit that nobody can tell of yet`() {
        val numbers = listOf("active", "steps").map { key -> known(key) { 90 } }
        fun movement(vararg standings: Standing) = Overview.of(today, numbers, standings = standings.toList()).area(HealthArea.MOVEMENT)
        val short = Standing.Activity(90, 4, Place.MISSED)
        val met = Standing.Strength(3.0, 4, Place.MET)
        val untold = movement(met, Standing.Activity(140, 2, Place.UNKNOWN))
        assertEquals(2, untold.reasons.size)
        assertEquals(null to "steps", untold.foremost to untold.lead?.kind?.key)
        assertEquals(Reason.Limit(short) to "active", movement(met, short).foremost to movement(met, short).lead?.kind?.key)
        val close = Standing.Activity(140, 4, Place.CLOSE)
        assertEquals(Reason.Limit(close), movement(met, close).foremost)
    }

    @Test
    fun `days out of the ordinary are in the average, and not in what changed`() {
        val ill = (today - 9..today - 1).toSet()
        val steps = known("steps") { 8_000 + 50 * wobble(it, 20) - if (today - it in ill) 7_000 else 0 }
        val number = Overview.of(today, listOf(steps), unusual = ill).area(HealthArea.MOVEMENT).numbers.single()
        assertEquals(Answer.ALIKE, number.change?.answer)
        assertEquals(27, number.average?.nights)
        assertTrue(number.value!! < 6_500, "they were days like any other for the average")
        assertFalse(of(steps).area(HealthArea.MOVEMENT).numbers.single().change?.answer == Answer.ALIKE)
    }

    @Test
    fun `a kind that nobody told the catalogue of has its place after the others`() {
        val lactate = HealthNumbers.of("lactate", HealthArea.FITNESS)
        val known = Known(lactate, watch, List(27) { Reading(today - 27 + it, 1.0 + it % 5) }, null)
        val area = Overview.of(today, listOf(known, known("effort") { 60 })).area(HealthArea.FITNESS)
        assertEquals(listOf("effort", "lactate"), area.numbers.map { it.kind.key })
        assertEquals(27, area.numbers.last().known)
    }

    @Test
    fun `a symptom is told by its days`() {
        val area = of(known("symptoms", 3..5) { 2 }).area(HealthArea.MIND)
        assertEquals(3.0, area.lead?.value)
        assertEquals(State.LEARNING, area.state)
        assertNull(area.lead?.change)
    }

    @Test
    fun `a VO2 max alone is enough to speak of the fitness, by its last value`() {
        val area = of(known("vo2", 3..20) { 40 + it }).area(HealthArea.FITNESS)
        assertEquals(43.0 to State.STEADY, area.lead?.value to area.state)
    }

    @Test
    fun `a fever and a glucose far off are of now, or not told`() {
        val now = 1_000_000_000L
        fun newest(value: Double, hours: Int) = Newest(now - hours * 3_600L, 0, value)
        assertEquals(Urgent.Fever(now - 3_600, 37.8, watch), Urgent.fever(newest(37.8, 1), watch, now))
        assertNull(Urgent.fever(newest(37.7, 1), watch, now))
        assertNull(Urgent.fever(newest(39.0, 25), watch, now), "of yesterday")
        assertEquals(true, Urgent.glucose(newest(53.0, 1), null, now)?.low)
        assertNull(Urgent.glucose(newest(54.0, 1), null, now))
        assertNull(Urgent.glucose(newest(250.0, 1), null, now))
        assertEquals(false, Urgent.glucose(newest(251.0, 1), null, now)?.low)
        assertNull(Urgent.glucose(newest(40.0, 25), null, now))
        assertNotNull(Urgent.fever(newest(38.0, -20), null, now), "by the clock of a thermometer that is ahead")
    }

    @Test
    fun `a very high pressure is told until it is taken again, for four weeks`() {
        val now = 1_000_000_000L
        assertEquals(Urgent.Pressure(now - 27 * 86_400, 181.0, 90.0, null), Urgent.pressure(now - 27 * 86_400, 181.0, 90.0, null, now))
        assertNull(Urgent.pressure(now - 29 * 86_400, 181.0, 90.0, null, now))
        assertNull(Urgent.pressure(now, 179.0, 109.0, null, now))
        assertNotNull(Urgent.pressure(now, 150.0, 110.0, null, now))
    }

    @Test
    fun `with nothing changed the page nearly always says so`() {
        val random = Random(20)
        fun gauss() = List(12) { random.nextDouble() }.sum() - 6
        // Everything that the days are held against each other for, of somebody with all of it, on whom nothing changes.
        val kinds = HealthNumbers.ALL.filter { it.compared == NumberKind.Compared.DAYS }
        assertTrue(kinds.size > 30)
        val lives = 200
        val wrong = (1..lives).count {
            val known = kinds.map { kind ->
                var off = 0.0
                Known(kind, null, List(57) { i ->
                    off = kind.carry * off + sqrt(1 - kind.carry * kind.carry) * gauss()
                    Reading(today - 56 + i, 100 + off * (kind.noticeable?.from(100.0) ?: 10.0) * 3)
                }, null)
            }
            Overview.of(today, known).changes.any { it.told }
        }
        // Each area may say one thing in twenty that isn't there, and most of the time none does.
        assertTrue(wrong <= lives / 10, "$wrong of $lives")
    }

    @Test
    fun `each area is looked at as a whole before its numbers`() {
        val random = Random(3)
        fun gauss() = List(12) { random.nextDouble() }.sum() - 6
        val kinds = HealthNumbers.ALL.filter { it.compared == NumberKind.Compared.DAYS && it.noticeable != null && !it.wholeDay }
        var apart = 0
        repeat(60) {
            // Some of them changed a little, so that how they are judged together decides which are told.
            val known = kinds.map { kind ->
                val more = random.nextInt(3) * 1.5
                Known(kind, null, List(56) { i -> Reading(today - 55 + i, 100 + kind.noticeable!!.from(100.0) * (3 * gauss() + if (i >= 28) more else 0.0)) }, null)
            }
            fun told(group: (NumberKind) -> Any?) = DayNumbers.lately(known.map { DayNumbers.Series(it.kind.key, it.days, it.kind.noticeable, it.kind.carry, group(it.kind)) }, today)
                .filter { it.answer == Answer.HIGHER || it.answer == Answer.LOWER }.map { it.key }.toSet()
            val byArea = told { it.area }
            assertEquals(byArea, Overview.of(today, known).changes.filter { it.told }.map { it.kind.key }.toSet())
            if (byArea != told { null }) apart++
        }
        assertTrue(apart > 3, "in one heap they would be the same but for $apart")
    }

    @Test
    fun `every measure of a night has its number`() {
        val kinds = Habits.Measure.entries.map { HealthNumbers.of(it) }
        assertEquals(kinds.size, kinds.distinct().size)
        kinds.zip(Habits.Measure.entries) { kind, measure ->
            assertEquals(measure.noticeable to NumberKind.Compared.NIGHTS, kind.noticeable to kind.compared)
            val difference = Habits.Difference(measure, Answer.HIGHER, 2.0, 1.0, Estimate(1.0, 0.5, 1.5, 28))
            assertEquals(Change(kind, null, Answer.HIGHER, difference.by, measure.noticeable.from(1.0), measure.byLength), Change.of(difference))
            assertEquals(difference.weight, Change.of(difference).weight)
        }
    }

    @Test
    fun `no key is there twice, and every area has a number`() {
        assertEquals(HealthNumbers.ALL.size, HealthNumbers.ALL.distinctBy { it.key }.size)
        assertEquals(HealthArea.entries, HealthNumbers.ALL.map { it.area }.distinct(), "in the order of the page")
    }
}
