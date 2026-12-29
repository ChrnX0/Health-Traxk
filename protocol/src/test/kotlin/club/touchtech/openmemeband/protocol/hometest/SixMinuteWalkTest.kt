package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.hometest.SixMinuteWalk.Cue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SixMinuteWalkTest {
    @Test
    fun `what is expected is the Brazilian study's own sum`() {
        // 890.46 - 6.11 * 45 + 0.0345 * 45² + 48.87 - 4.87 * 80 / 1.75²
        val man = assertNotNull(SixMinuteWalk.expected(sex = 1, ageYears = 45, heightCm = 175.0, weightKg = 80.0))
        assertEquals(607.03, man.metres, 0.01)
        assertEquals(607.03 - 127.0, man.least, 0.1)
        assertEquals(607.03 + 127.0, man.most, 0.1)
        val woman = assertNotNull(SixMinuteWalk.expected(sex = 2, ageYears = 45, heightCm = 175.0, weightKg = 80.0))
        assertEquals(48.87, man.metres - woman.metres, 0.001)
    }

    @Test
    fun `whom the study didn't measure it can't tell of`() {
        fun known(sex: Int = 1, age: Int = 45, height: Double = 175.0, weight: Double = 80.0) = SixMinuteWalk.expected(sex, age, height, weight) != null
        assertTrue(known() && known(age = 19) && known(age = 79))
        assertFalse(known(age = 18) || known(age = 80) || known(sex = 0) || known(height = 0.0) || known(weight = 0.0))
        // Index of 17.9 and of 40.2.
        assertFalse(known(weight = 55.0) || known(weight = 123.0))
        assertTrue(known(weight = 56.0) && known(weight = 122.0))
    }

    @Test
    fun `two walks differ only when chance can't explain it`() {
        assertFalse(SixMinuteWalk.differ(600.0, 697.0) || SixMinuteWalk.differ(697.0, 600.0))
        assertTrue(SixMinuteWalk.differ(600.0, 698.0) && SixMinuteWalk.differ(698.0, 600.0))
    }

    @Test
    fun `a heart that beats fast at rest, or a high pressure, speaks against it`() {
        assertFalse(SixMinuteWalk.tooFast(120))
        assertTrue(SixMinuteWalk.tooFast(121))
        assertFalse(SixMinuteWalk.tooHigh(180, 100))
        assertTrue(SixMinuteWalk.tooHigh(181, 80))
        assertTrue(SixMinuteWalk.tooHigh(130, 101))
    }

    @Test
    fun `each minute has its phrase, said once`() {
        val cues = SixMinuteWalk.Cues()
        val said = (0..361_000 step 250).mapNotNull { ms -> cues.at(ms.toLong(), restingSinceMs = null)?.let { it to ms / 1000 } }
        assertEquals(
            listOf(Cue.FIVE_LEFT to 60, Cue.FOUR_LEFT to 120, Cue.HALFWAY to 180, Cue.TWO_LEFT to 240, Cue.ONE_LEFT to 300, Cue.STOP to 360),
            said,
        )
    }

    @Test
    fun `a phone that slept over a phrase says only the last one`() {
        val cues = SixMinuteWalk.Cues()
        assertEquals(null, cues.at(59_000, null))
        assertEquals(Cue.HALFWAY, cues.at(200_000, null))
        assertEquals(null, cues.at(201_000, null))
        assertEquals(Cue.STOP, cues.at(400_000, null))
        assertEquals(null, cues.at(401_000, null))
    }

    @Test
    fun `who rests is asked to go on every thirty seconds, and never on top of a minute's phrase`() {
        val cues = SixMinuteWalk.Cues()
        // Standing since 70 seconds, going on at 145, and standing again from 200 to the end.
        val said = (0..360).mapNotNull { s ->
            val since = when (s) { in 75..145 -> 70_000L; in 205..360 -> 200_000L; else -> null }
            cues.at(s * 1000L, since)?.let { it to s }
        }
        assertEquals(
            listOf(
                Cue.FIVE_LEFT to 60, Cue.GO_ON to 100, Cue.FOUR_LEFT to 120, Cue.GO_ON to 130, Cue.HALFWAY to 180, Cue.GO_ON to 230, Cue.TWO_LEFT to 240,
                Cue.GO_ON to 260, Cue.GO_ON to 290, Cue.ONE_LEFT to 300, Cue.GO_ON to 320, Cue.GO_ON to 350, Cue.STOP to 360,
            ),
            said,
        )
    }

    @Test
    fun `a word to go on waits until the minute's phrase is over`() {
        val cues = SixMinuteWalk.Cues()
        // Due at 115, five seconds before a minute's phrase.
        val said = (0..200).mapNotNull { s -> cues.at(s * 1000L, 85_000L.takeIf { s >= 90 })?.let { it to s } }
        assertEquals(listOf(Cue.FIVE_LEFT to 60, Cue.FOUR_LEFT to 120, Cue.GO_ON to 130, Cue.GO_ON to 160, Cue.HALFWAY to 180, Cue.GO_ON to 190), said)
    }

    private fun body(vararg told: Pair<Int, RealtimeStats>) = WalkBody().apply { told.forEach { (s, stats) -> add(s * 1000L, stats) } }

    private fun stats(bpm: Int? = null, steps: Int? = null) = RealtimeStats(steps, null, bpm, null)

    @Test
    fun `the pulse is told of before, at the end and a minute after`() {
        val told = body(
            *(0..60 step 3).map { it to stats(70 + it % 2) }.toTypedArray(),
            *(63..420 step 3).map { it to stats(minOf(75 + (it - 60) / 2, 121)) }.toTypedArray(),
            *(423..490 step 3).map { it to stats(121 - (it - 420) / 2) }.toTypedArray(),
        ).told(60_000, 420_000)
        assertEquals(70, told.before)
        assertEquals(121, told.end)
        assertEquals(121, told.highest)
        assertEquals(51, told.rise)
        assertEquals(30, told.drop?.bpm)
    }

    @Test
    fun `without a pulse near its moment there is none`() {
        val told = body(0 to stats(70), 200 to stats(110), 430 to stats(100)).told(120_000, 480_000)
        assertNull(told.before)
        assertNull(told.end)
        assertNull(told.rise)
        assertNull(told.drop)
        assertEquals(110, told.highest)
        val none = body().told(0, 360_000)
        assertEquals(WalkBody.Told(null, null, null, null, null), none)
    }

    @Test
    fun `an odd reading before the start doesn't count`() =
        assertEquals(70, body(20 to stats(70), 25 to stats(69), 30 to stats(150), 35 to stats(71), 40 to stats(70), 100 to stats(90)).told(45_000, 405_000).before)

    @Test
    fun `steps are counted from the start to the end, between two messages as if walked evenly`() {
        // 100 steps a minute since long before, told every four seconds.
        val told = body(*(0..500 step 4).map { it to stats(steps = 5000 + it * 100 / 60) }.toTypedArray()).told(62_000, 422_000)
        assertEquals(600.0, assertNotNull(told.steps).toDouble(), 2.0)
    }

    @Test
    fun `steps of half the walk are no count, nor those over midnight`() {
        assertNull(body(*(0..300 step 4).map { it to stats(steps = 5000 + it) }.toTypedArray()).told(62_000, 422_000).steps)
        assertNull(body(*(120..500 step 4).map { it to stats(steps = 5000 + it) }.toTypedArray()).told(62_000, 422_000).steps)
        assertNull(body(*(0..500 step 4).map { it to stats(steps = if (it < 200) 5000 + it else it) }.toTypedArray()).told(62_000, 422_000).steps)
        // A band that doesn't count at all.
        assertNull(body(*(0..500 step 4).map { it to stats(steps = 5000) }.toTypedArray()).told(62_000, 422_000).steps)
    }
}
