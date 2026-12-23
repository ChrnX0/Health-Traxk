package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Second 0 is when the workout begins. The steady clock says something else than nought by then, as on a phone. */
class PhoneRecordTest {
    private val start = 1_700_000_000L
    private val clock = 5_000_000L

    private fun at(second: Int) = clock + second * 1000L

    private fun record(
        onFoot: Boolean = true,
        byGps: Boolean = false,
        from: PhoneRecord.Saved = PhoneRecord.Saved(sport = 3, start = start, beganAt = at(0)),
    ) = PhoneRecord(from, PhoneRecord.Measures(onFoot, byGps), limits = SportZones.fromMax(200))

    /** One message of the band: at 3 m/s and 160 steps a minute since [begun], unless told otherwise. */
    private fun PhoneRecord.band(second: Int, begun: Int = 0, hr: Int? = 150, metres: Int? = (second - begun) * 3, kcal: Int? = (second - begun) / 6) =
        heard(at(second), WorkoutMessage.Stats(hr, kcal, (second - begun) * 160 / 60, metres))

    /** One fix, [north] metres from where it began. */
    private fun PhoneRecord.phone(second: Int, north: Double, speed: Double = 3.0, accuracy: Double = 5.0) = fix(
        at(second),
        PhoneFix(start + second, -23.55 + north / 111_195, -46.63, null, speed.toFloat(), null, accuracy.toFloat(), null),
    )

    private fun near(expected: Int, slack: Int, actual: Int?) =
        assertTrue(actual != null && abs(actual - expected) <= slack, "expected $expected ± $slack, was $actual")

    // --- what the band says ---

    @Test
    fun `it ends with the last totals the band gave`() {
        val r = record()
        (0..600).forEach { r.band(it) }
        val t = r.totals(at(600))
        assertEquals(listOf(600, 1800, 100, 1600), listOf(t.seconds, t.distanceM, t.calories, t.steps))
        assertEquals(start + 600, t.end)
    }

    @Test
    fun `when the band starts counting again the totals go on`() {
        val r = record()
        (0..600).forEach { r.band(it) }
        // Out of reach for a minute, then the same workout started over on the band.
        (660..960).forEach { r.band(it, begun = 660) }
        val t = r.totals(at(960))
        assertEquals(listOf(960, 1800 + 900, 100 + 50, 1600 + 800), listOf(t.seconds, t.distanceM, t.calories, t.steps))
    }

    @Test
    fun `what the band leaves out stays unknown`() {
        val r = record()
        (0..60).forEach { r.heard(at(it), WorkoutMessage.Stats(null, null, null, null)) }
        val t = r.totals(at(60))
        assertEquals(listOf(null, null, null, null, null, null), listOf(t.distanceM, t.calories, t.steps, t.averageHeartRate, t.maxHeartRate, t.minHeartRate))
    }

    @Test
    fun `the pulse of the record is the average by time with the lowest and the highest`() {
        val r = record()
        (0..99).forEach { r.band(it, hr = 100) }
        (100..199).forEach { r.band(it, hr = 160) }
        r.band(200, hr = null)
        val t = r.totals(at(200))
        assertEquals(listOf(130, 160, 100), listOf(t.averageHeartRate, t.maxHeartRate, t.minHeartRate))
    }

    @Test
    fun `pace and cadence are those of the time without pauses`() {
        val r = record()
        (0..600).forEach { r.band(it) }
        r.pause(at(600))
        val t = r.totals(at(900))
        // 1800 m and 1600 steps in 600 s.
        assertEquals(listOf(600, 333, 160), listOf(t.seconds, t.paceSeconds, t.cadence))
        assertEquals(start + 900, t.end)
    }

    @Test
    fun `a sport not done on foot has no steps no pace and no distance by steps`() {
        val r = record(onFoot = false)
        (0..600).forEach { r.band(it) }
        val t = r.totals(at(600))
        assertEquals(listOf(null, null, null, null), listOf(t.distanceM, t.steps, t.paceSeconds, t.cadence))
        assertEquals(100, t.calories)
        assertNull(r.numbers(at(600)).distanceM)
        assertNull(r.numbers(at(600)).steps)
    }

    // --- pauses ---

    @Test
    fun `a pause stops the time`() {
        val r = record()
        assertEquals(100, r.seconds(at(100)))
        r.pause(at(100))
        assertEquals(100, r.seconds(at(250)))
        assertTrue(r.paused)
        r.resume(at(400))
        assertFalse(r.paused)
        assertEquals(200, r.seconds(at(500)))
    }

    @Test
    fun `pausing twice or resuming what runs changes nothing`() {
        val r = record()
        r.resume(at(50))
        r.pause(at(100))
        r.pause(at(200))
        r.resume(at(400))
        r.resume(at(450))
        assertEquals(200, r.seconds(at(500)))
    }

    @Test
    fun `what the band counts during a pause is left out but the pulse shows`() {
        val r = record()
        (0..100).forEach { r.band(it) }
        r.pause(at(100))
        (101..200).forEach { r.band(it, hr = 90) }
        assertEquals(90, r.numbers(at(200)).heartRate)
        assertNull(r.numbers(at(200)).paceSeconds)
        r.resume(at(200))
        (201..300).forEach { r.band(it) }
        val t = r.totals(at(300))
        assertEquals(listOf(200, 600), listOf(t.seconds, t.distanceM))
        // The slow beats of the rest are not those of the workout.
        assertEquals(150, t.minHeartRate)
    }

    // --- readings ---

    @Test
    fun `each message leaves a reading with the time on the wall`() {
        val r = record()
        (0..30).forEach { r.band(it) }
        val readings = r.readings()
        assertEquals((0..30).map { start + it }, readings.map { it.time })
        assertTrue(readings.all { it.heartRate == 150 })
        val last = readings.last()
        assertEquals(3.0, last.speed!!, 0.1)
        near(160, 6, last.cadence)
        assertEquals(emptyList(), r.readings())
    }

    @Test
    fun `the first readings have no speed yet and someone standing goes at nought`() {
        val r = record()
        r.band(0)
        (1..40).forEach { r.band(it, metres = 0) }
        val readings = r.readings()
        assertEquals(listOf(null, null, null, 0.0), readings.take(4).map { it.speed })
        assertEquals(0.0, readings.last().speed)
    }

    @Test
    fun `two messages in one second leave one reading`() {
        val r = record()
        r.heard(at(10), WorkoutMessage.Stats(120, 1, 10, 10))
        r.heard(at(10) + 400, WorkoutMessage.Stats(130, 1, 11, 11))
        r.heard(at(11), WorkoutMessage.Stats(140, 1, 12, 12))
        assertEquals(listOf(start + 10 to 120, start + 11 to 140), r.readings().map { it.time to it.heartRate })
    }

    @Test
    fun `a pause leaves no readings and none of its standing in the speed after it`() {
        val r = record()
        (0..30).forEach { r.band(it) }
        r.pause(at(30))
        (31..90).forEach { r.band(it, metres = 90) }
        r.resume(at(90))
        (91..110).forEach { r.band(it, metres = 90 + (it - 90) * 3) }
        val readings = r.readings()
        assertEquals((0..30).toList() + (91..110), readings.map { (it.time - start).toInt() })
        assertTrue(readings.drop(31).mapNotNull { it.speed }.all { it > 2.9 })
    }

    // --- the phone's own distance ---

    @Test
    fun `outdoors the distance is the way the phone went`() {
        val r = record(byGps = true)
        (0..300).forEach {
            r.phone(it, north = it * 2.5)
            r.band(it)
        }
        near(750, 1, r.totals(at(300)).distanceM)
        near(750, 1, r.numbers(at(300)).distanceM)
        // The pulse comes from the band all the same.
        assertTrue(r.readings().drop(1).all { it.heartRate == 150 })
        // Ended between two messages, the last step is in it.
        r.phone(303, north = 757.5)
        near(757, 1, r.totals(at(303)).distanceM)
    }

    @Test
    fun `until the phone knows where it is the steps count`() {
        val r = record(byGps = true)
        (0..40).forEach { r.band(it) }
        assertEquals(120, r.numbers(at(40)).distanceM)
        (41..140).forEach {
            r.phone(it, north = it * 2.5)
            r.band(it)
        }
        // 120 m by steps and then 99 s at 2.5 m/s; the steps of the second in between may go either way.
        near(120 + 248, 3, r.totals(at(140)).distanceM)
    }

    @Test
    fun `when the phone loses its place the steps count until it is back`() {
        val r = record(byGps = true)
        (0..100).forEach {
            r.phone(it, north = it * 3.0)
            r.band(it)
        }
        (101..200).forEach { r.band(it) }
        near(600, 3, r.numbers(at(200)).distanceM)
        // Out again only 90 m further, by a way round of 300 m.
        r.phone(201, north = 390.0)
        r.band(201)
        near(603, 5, r.numbers(at(201)).distanceM)
    }

    @Test
    fun `a fix too unsure to use leaves the steps counting`() {
        val r = record(byGps = true)
        (0..100).forEach {
            r.phone(it, north = it * 3.0)
            r.band(it)
        }
        (101..200).forEach {
            r.phone(it, north = 300.0, accuracy = 80.0)
            r.band(it)
        }
        near(600, 3, r.numbers(at(200)).distanceM)
    }

    @Test
    fun `the way straight through a tunnel counts when it is longer than the steps say`() {
        val r = record(byGps = true)
        (0..100).forEach {
            r.phone(it, north = it * 3.0)
            r.band(it)
        }
        (101..200).forEach { r.band(it, metres = 300) }
        r.phone(201, north = 603.0)
        r.band(201, metres = 300)
        near(603, 2, r.numbers(at(201)).distanceM)
    }

    @Test
    fun `on a bike the steps say nothing about the distance`() {
        val r = record(onFoot = false, byGps = true)
        (0..60).forEach { r.band(it) }
        assertNull(r.numbers(at(60)).distanceM)
        (61..160).forEach {
            r.phone(it, north = (it - 61) * 15.0, speed = 15.0)
            r.band(it)
        }
        near(1485, 1, r.totals(at(160)).distanceM)
        assertNull(r.totals(at(160)).steps)
        assertNull(r.totals(at(160)).paceSeconds)
    }

    @Test
    fun `the shown distance never goes back`() {
        val r = record(byGps = true)
        val shown = (0..400).map {
            // The phone knows its place only every other half minute.
            if (it / 30 % 2 == 0) r.phone(it, north = it * 2.0, speed = 2.0)
            r.band(it)
            r.numbers(at(it)).distanceM!!
        }
        assertEquals(shown.sorted(), shown)
    }

    @Test
    fun `what the phone moved during a pause is not part of the way`() {
        val r = record(byGps = true)
        (0..100).forEach {
            r.phone(it, north = it * 3.0)
            r.band(it)
        }
        r.pause(at(100))
        (101..160).forEach { assertFalse(r.phone(it, north = 300 + (it - 100) * 10.0, speed = 10.0)) }
        r.resume(at(160))
        (161..200).forEach {
            r.phone(it, north = 900 + (it - 160) * 3.0)
            r.band(it, metres = 300 + (it - 160) * 3)
        }
        near(300 + 120, 4, r.totals(at(200)).distanceM)
    }

    @Test
    fun `it says which fixes the route is made of`() {
        val r = record(byGps = true)
        assertEquals(listOf(true, false, true), listOf(0, 1, 2).map { r.phone(it, north = it * 3.0) })
        assertFalse(record(byGps = false).phone(0, north = 0.0))
    }

    @Test
    fun `without the band the phone goes on by itself`() {
        val r = record(byGps = true)
        (0..100).forEach {
            r.phone(it, north = it * 3.0)
            r.band(it)
        }
        (101..400).forEach { r.phone(it, north = it * 3.0) }
        near(1200, 1, r.totals(at(400)).distanceM)
        val alone = r.readings().filter { it.time > start + 110 }
        assertTrue(alone.size > 280, "${alone.size} readings")
        assertTrue(alone.all { it.heartRate == null && it.cadence == null && it.speed!! in 2.9..3.1 }, "${alone.first()}")
        assertEquals(1, r.snapshot().splits.size)
        near(333, 2, r.snapshot().splits.single().seconds)
        // The pulse of before is not the pulse of now.
        assertNull(r.numbers(at(400)).heartRate)
        // Someone under way is still at it. Standing somewhere is no sign of a workout.
        assertTrue(r.seen >= at(398))
        val seen = r.seen
        (401..500).forEach { r.phone(it, north = 1200.0, speed = 0.0) }
        assertEquals(seen, r.seen)
    }

    // --- what the wrist is told ---

    @Test
    fun `the wrist gets the numbers of the moment`() {
        val r = record()
        (0..300).forEach { r.band(it) }
        val n = r.numbers(at(300))
        assertEquals(listOf(300, 150, 50, 900, 800), listOf(n.seconds, n.heartRate, n.calories, n.distanceM, n.steps))
        near(333, 3, n.paceSeconds)
        near(333, 1, n.averagePaceSeconds)
        near(160, 4, n.cadence)
        // 3 m/s at 160 steps a minute.
        near(112, 4, n.strideCm)
        assertNull(n.kilometreSeconds)
    }

    @Test
    fun `before the band has said anything there is only the time`() {
        assertEquals(PhoneNumbers(seconds = 2), record().numbers(at(2)))
    }

    @Test
    fun `the first metres make no average pace`() {
        val r = record()
        (0..10).forEach { r.band(it) }
        assertNull(r.numbers(at(10)).averagePaceSeconds)
    }

    @Test
    fun `a kilometre is announced once`() {
        val r = record()
        val told = (0..700).mapNotNull {
            r.band(it)
            val n = r.numbers(at(it))
            n.kilometreSeconds?.let { seconds -> Triple(it, n.distanceM, seconds) }
        }
        assertEquals(listOf(Triple(334, 1002, 333), Triple(667, 2001, 333)), told)
    }

    @Test
    fun `a kilometre finished out of reach is not announced long after`() {
        val r = record(byGps = true)
        (0..300).forEach {
            r.phone(it, north = it * 3.0)
            r.band(it)
            r.numbers(at(it))
        }
        (301..400).forEach { r.phone(it, north = it * 3.0) }
        r.band(401, begun = 401)
        assertNull(r.numbers(at(401)).kilometreSeconds)
        r.band(402, begun = 401)
        assertNull(r.numbers(at(402)).kilometreSeconds)
    }

    // --- short ones ---

    @Test
    fun `a minute or a hundred metres make a workout`() {
        val short = record()
        (0..30).forEach { short.band(it) }
        assertFalse(short.worthKeeping(at(30)))
        assertTrue(short.worthKeeping(at(60)))
        val fast = record()
        (0..34).forEach { fast.band(it) }
        assertTrue(fast.worthKeeping(at(34)))
    }

    // --- signs of it ---

    @Test
    fun `it says when it would have begun without its pauses`() {
        val r = record()
        (0..60).forEach { r.band(it) }
        r.pause(at(60))
        assertEquals(at(60), r.pausedAt)
        r.resume(at(100))
        assertNull(r.pausedAt)
        assertEquals(at(40), r.startedAt)
    }

    @Test
    fun `the end of a pause is a sign of it and so is the band's word that it runs`() {
        val r = record()
        r.pause(at(60))
        assertEquals(at(0), r.seen, "an order to pause may find no workout")
        r.resume(at(100))
        assertEquals(at(100), r.seen)
        r.alive(at(160))
        assertEquals(at(160), r.seen)
    }

    @Test
    fun `over before the pause was pressed it is as long as it was then`() {
        val r = record()
        (0..90).forEach { r.band(it) }
        r.pause(at(110))
        assertEquals(90, r.totals(at(90)).seconds)
        assertEquals(start + 90, r.totals(at(90)).end)
        assertEquals(110, r.totals(at(300)).seconds)
    }

    @Test
    fun `a pulse from elsewhere counts but is no sign of it`() {
        val r = record()
        (0..60).forEach { r.pulse(at(it), if (it < 30) 100 else 160) }
        assertEquals(160, r.numbers(at(60)).heartRate)
        val t = r.totals(at(60))
        assertEquals(listOf(130, 160, 100), listOf(t.averageHeartRate, t.maxHeartRate, t.minHeartRate))
        assertEquals((0..60).toList(), r.readings().map { (it.time - start).toInt() })
        assertEquals(at(0), r.seen)
    }

    @Test
    fun `a pulse from elsewhere counts for nothing in a pause`() {
        val r = record()
        (0..60).forEach { r.pulse(at(it), 120) }
        r.pause(at(60))
        r.readings()
        r.pulse(at(70), 90)
        assertEquals(90, r.numbers(at(70)).heartRate)
        assertEquals(120, r.totals(at(70)).minHeartRate)
        assertEquals(0, r.readings().size)
    }

    // --- going on after the app was closed ---

    @Test
    fun `it goes on from what was saved`() {
        val before = record()
        (0..600).forEach { before.band(it) }
        before.pause(at(600))
        before.resume(at(700))
        (701..800).forEach { before.band(it, metres = 1800 + (it - 700) * 3) }
        val saved = before.save()
        assertEquals(at(800), saved.seen)

        val after = record(from = saved)
        // The band has started the workout over.
        (860..960).forEach { after.band(it, begun = 860, hr = 170) }
        val t = after.totals(at(960))
        assertEquals(listOf(860, 2100 + 300), listOf(t.seconds, t.distanceM))
        assertEquals(start + 960, t.end)
        assertEquals(listOf(170, 150), listOf(t.maxHeartRate, t.minHeartRate))
        assertEquals(2, after.snapshot().splits.size)
        assertNull(after.numbers(at(960)).kilometreSeconds)
    }

    @Test
    fun `when the band never noticed the app was away nothing counts twice`() {
        val before = record()
        (0..600).forEach { before.band(it) }
        val after = record(from = before.save())
        (605..700).forEach { after.band(it) }
        val t = after.totals(at(700))
        assertEquals(listOf(2100, 700 / 6, 700 * 160 / 60), listOf(t.distanceM, t.calories, t.steps))
    }

    @Test
    fun `saved during a pause it is still paused`() {
        val before = record()
        (0..100).forEach { before.band(it) }
        before.pause(at(100))
        val after = record(from = before.save())
        assertTrue(after.paused)
        assertEquals(100, after.seconds(at(500)))
    }

    @Test
    fun `the way by the phone goes on from the saved one`() {
        val before = record(byGps = true)
        (0..100).forEach {
            before.phone(it, north = it * 3.0)
            before.band(it)
        }
        val after = record(byGps = true, from = before.save())
        (120..200).forEach {
            after.phone(it, north = it * 3.0)
            after.band(it, begun = 119)
        }
        // Straight across the 60 m nobody saw: the time counts them too.
        near(300 + 60 + 240, 4, after.totals(at(200)).distanceM)
        assertNotNull(after.snapshot().paceSeconds)
    }

    @Test
    fun `where it was paused is no place to go on from`() {
        val before = record(byGps = true)
        (0..100).forEach { before.phone(it, north = it * 3.0) }
        before.pause(at(100))
        val after = record(byGps = true, from = before.save())
        after.resume(at(200))
        (201..250).forEach { after.phone(it, north = 500 + (it - 201) * 3.0) }
        near(300 + 147, 4, after.totals(at(250)).distanceM)
    }
}
