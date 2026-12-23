package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveSessionTest {
    private val limits = SportZones.fromMax(200)

    private fun stats(second: Int, speed: Double = 2.5, hr: Int? = 150, raw: LiveRaw = LiveRaw()) =
        WorkoutMessage.Stats(hr, null, second * 160 / 60, (second * speed).toInt(), raw)

    private fun LiveSession.run(seconds: IntRange, raw: LiveRaw = LiveRaw()) = seconds.forEach { add(it * 1000L, stats(it, raw = raw)) }

    @Test
    fun `reads the unconfirmed fields as they come`() {
        val body = ProtoWriter().uint(1, 120).uint(4, 900).uint(8, 80).uint(14, 400).float(15, 2.5f).uint(17, 3)
        val cmd = ProtoWriter().uint(1, 8).uint(2, 50).message(ActivitySync.F_HEALTH, ProtoWriter().message(42, body)).toByteArray()
        val s = LiveWorkout.parse(LiveWorkout.SUB_STATS, ProtoMessage.parse(cmd)) as WorkoutMessage.Stats
        assertEquals(120, s.heartRate)
        assertEquals(LiveRaw(cadence = 80, pace = 400, speed = 2.5f, fields = setOf(8, 14, 15, 17)), s.raw)
    }

    @Test
    fun `works out pace cadence splits and effort`() {
        val live = LiveSession(limits)
        live.run(0..900)
        val s = live.snapshot()
        assertTrue(s.paceSeconds!! in 390..410)
        assertTrue(s.cadence!! in 155..165)
        assertEquals(listOf(1, 2), s.splits.map { it.km })
        assertTrue(s.splits.all { it.seconds in 399..401 })
        assertEquals(150, s.averageHeartRate)
        assertEquals(3, s.zone)
        assertEquals(listOf(0, 0, 900, 0, 0), s.zoneSeconds)
        assertEquals(45, s.effort)
    }

    @Test
    fun `a pause adds no time`() {
        val live = LiveSession(limits)
        live.run(0..300)
        live.pause()
        live.add(400_000, stats(300))
        live.resume()
        (300..500).forEach { live.add((it + 600) * 1000L, stats(it)) }
        val s = live.snapshot()
        assertEquals(500, s.zoneSeconds.sum())
        assertEquals(400, s.splits.single().seconds)
    }

    @Test
    fun `a kilometre partly unheard has no time`() {
        val live = LiveSession(limits)
        live.run(0..200)
        live.run(260..900)
        assertEquals(listOf(null, 400), live.snapshot().splits.map { it.seconds })
    }

    @Test
    fun `a saved session goes on from where it was`() {
        val before = LiveSession(limits)
        before.run(0..600)
        val after = LiveSession(limits, before.save())
        assertEquals(before.snapshot().copy(zone = null, paceSeconds = null, cadence = null), after.snapshot())
        // Another app start, so another clock could be running too: only the gaps between messages count.
        after.run(700..1300)
        val s = after.snapshot()
        assertEquals(150, s.averageHeartRate)
        assertEquals(1200, s.zoneSeconds.sum())
        assertEquals(60, s.effort)
        assertEquals(listOf(400, null, 400), s.splits.map { it.seconds })
    }

    @Test
    fun `joining late doesn't time the kilometre under way`() {
        val live = LiveSession(null)
        live.run(100..900)
        val s = live.snapshot()
        assertEquals(listOf(null, 400), s.splits.map { it.seconds })
        assertNull(s.effort)
        assertNull(s.zone)
    }

    @Test
    fun `standing still has no pace`() {
        val live = LiveSession(limits)
        (0..60).forEach { live.add(it * 1000L, WorkoutMessage.Stats(null, null, 0, 0)) }
        assertNull(live.snapshot().paceSeconds)
        assertNull(live.snapshot().averageHeartRate)
    }

    @Test
    fun `recognises the unit of a field that fits and none for one that doesn't`() {
        val live = LiveSession(limits)
        live.run(0..200, LiveRaw(speed = 9f, cadence = 80, pace = 77, stride = 94))
        assertEquals("km/h", live.check(LiveSession.Field.SPEED).unit)
        assertEquals("strides/min", live.check(LiveSession.Field.CADENCE).unit)
        assertEquals("cm", live.check(LiveSession.Field.STRIDE).unit)
        assertNull(live.check(LiveSession.Field.PACE).unit)
        assertTrue(live.check(LiveSession.Field.PACE).compared > 60)
    }

    @Test
    fun `a few messages prove nothing`() {
        val live = LiveSession(limits)
        live.run(0..40, LiveRaw(speed = 2.5f))
        assertNull(live.check(LiveSession.Field.SPEED).unit)
    }
}
