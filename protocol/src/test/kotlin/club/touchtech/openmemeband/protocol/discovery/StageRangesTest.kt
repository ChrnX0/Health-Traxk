package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.SleepStage.AWAKE
import club.touchtech.openmemeband.protocol.activity.SleepStage.DEEP
import club.touchtech.openmemeband.protocol.activity.SleepStage.LIGHT
import club.touchtech.openmemeband.protocol.activity.SleepStage.REM
import club.touchtech.openmemeband.protocol.activity.SleepStageMinutes
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Position
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.random.asJavaRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Made-up nights: the deep sleep comes in the first hours, and REM the more the longer one sleeps. */
class StageRangesTest {
    private val day = 1_000L

    /** A night of [asleep] minutes, with [awake] more in between. */
    private fun night(asleep: Int, deep: Int = 75, rem: Int = rem(asleep), awake: Int? = 20) = SleepStageMinutes(deep, asleep - deep - rem, rem, awake)

    /** A third of what goes past the first two hours. */
    private fun rem(asleep: Int): Int = (asleep - 120) / 3

    /** Six weeks of nights of 6 to 8 hours, none quite like the one before. */
    private fun sixWeeks(of: (back: Int) -> SleepStageMinutes = { ordinary(it) }): Map<Long, SleepStageMinutes> = (1..42).associate { day - it to of(it) }

    private fun ordinary(back: Int): SleepStageMinutes {
        val asleep = 360 + back * 37 % 121
        return night(asleep, deep = 75 + back % 5 * 6 - 12, rem = rem(asleep) + back % 7 * 5 - 15, awake = 20 + back % 6 * 3)
    }

    private fun usual(night: SleepStageMinutes, nights: Map<Long, SleepStageMinutes> = sixWeeks(), unusual: Set<Long> = emptySet()) =
        StageRanges.before(nights, day, night, unusual)

    private fun Map<SleepStage, IntRange>.place(stage: SleepStage, minutes: Int) = getValue(stage).position(minutes)

    @Test
    fun `a short night has no less REM than usual, for it is held against what is usual in one as short`() {
        val short = night(270)
        val usual = usual(short)
        assertEquals(setOf(DEEP, LIGHT, REM, AWAKE), usual.keys)
        for ((stage, minutes) in listOf(DEEP to short.deep!!, LIGHT to short.light!!, REM to short.rem!!)) {
            assertEquals(Position.WITHIN, usual.place(stage, minutes), "$stage: $minutes in ${usual[stage]}")
        }
        val whole = PersonalRange.wholeBefore(sixWeeks().map { (d, n) -> Reading(d, n.rem!!.toDouble()) }, day)!!
        assertEquals(Position.BELOW, whole.position(short.rem), "against the nights as they come, of 6 to 8 hours: $whole")
    }

    @Test
    fun `a long night has no more REM than usual either`() {
        val long = night(590)
        assertEquals(Position.WITHIN, usual(long).place(REM, long.rem!!), "${usual(long)}")
        assertEquals(Position.WITHIN, usual(long).place(LIGHT, long.light!!))
    }

    @Test
    fun `less of a stage than a night as long has is told, and more too`() {
        val seven = night(420)
        assertEquals(Position.BELOW, usual(seven).place(REM, seven.rem!! * 6 / 10))
        assertEquals(Position.ABOVE, usual(seven).place(REM, seven.rem * 14 / 10))
        assertEquals(Position.BELOW, usual(seven).place(DEEP, seven.deep!! * 6 / 10))
        assertEquals(Position.BELOW, usual(night(300)).place(REM, 20), "a short night has less of it, and not that little")
    }

    @Test
    fun `the time awake is held against the part of the night it usually takes`() {
        // A tenth of every night, and always up at the same time: who lies awake longer sleeps less.
        val nights = (1..42).associate { back -> (400 + back * 37 % 121).let { span -> day - back to night(span * 9 / 10, awake = span / 10 + back % 5 * 2 - 4) } }
        val bad = night(330, awake = 130)
        assertEquals(Position.ABOVE, usual(bad, nights).place(AWAKE, 130))
        assertEquals(46.0, usual(bad, nights).getValue(AWAKE).let { (it.first + it.last) / 2.0 }, 2.0, "a tenth of the 460 minutes, not of the 330 asleep")
        for (long in listOf(night(522, awake = 58), night(270, awake = 30))) {
            assertEquals(Position.WITHIN, usual(long, nights).place(AWAKE, long.awake!!), "${usual(long, nights)}")
        }
        val range = usual(night(450, awake = 50), nights).getValue(AWAKE)
        assertEquals(50.0, (range.first + range.last) / 2.0, 2.0, "a tenth of 500 minutes: $range")
    }

    @Test
    fun `a night made long by lying awake doesn't make that usual of long nights, nor being awake at all odd in a short one`() {
        // Nobody wakes this person up: about seven hours asleep every night, and in bed for as much longer as they lay awake.
        val nights = (1..42).associate { back -> day - back to night(410 + back % 3 * 10, awake = 15 + back * 7 % 31) }
        val short = night(300, awake = 20)
        assertEquals(Position.WITHIN, usual(short, nights).place(AWAKE, 20), "${usual(short, nights)}")
        val restless = night(420, awake = 110)
        assertEquals(Position.ABOVE, usual(restless, nights).place(AWAKE, 110), "${usual(restless, nights)}")
    }

    @Test
    fun `with less than a week of nights nothing is usual`() {
        val seven = sixWeeks().filterKeys { it >= day - 7 }
        assertEquals(4, usual(night(420), seven).size)
        assertEquals(emptyMap(), usual(night(420), seven - (day - 3)))
        assertEquals(emptyMap(), usual(night(420), emptyMap()))
    }

    @Test
    fun `the marked days, the night itself, the ones after it and those of long ago don't count`() {
        val told = usual(night(420))
        assertEquals(4, told.size)
        val sick = night(420, deep = 0, rem = 0, awake = 200)
        val others = (-3L..0L).associate { day - it to sick } + (43L..90L).associate { day - it to sick }
        assertEquals(told, usual(night(420), sixWeeks() + others))
        val fever = (5L..12L).map { day - it }.toSet()
        assertEquals(usual(night(420), sixWeeks() - fever), usual(night(420), sixWeeks() + fever.associateWith { sick }, unusual = fever))
    }

    @Test
    fun `a night whose stages aren't known is left out, and never taken for one without them`() {
        val unknown = SleepStageMinutes(null, null, null, null)
        val halves = sixWeeks() + (2L..20L step 2).associate { day - it to unknown }
        assertEquals(usual(night(420), sixWeeks() - (2L..20L step 2).map { day - it }.toSet()), usual(night(420), halves))
        assertEquals(emptyMap(), usual(unknown))
        val noAwake = sixWeeks { ordinary(it).copy(awake = null) }
        assertEquals(setOf(DEEP, LIGHT, REM), usual(night(420), noAwake).keys, "what is known is told all the same")
        assertEquals(setOf(DEEP, LIGHT, REM), usual(night(420, awake = null)).keys)
        val nothing = SleepStageMinutes(0, 0, 0, 0)
        assertEquals(emptyMap(), usual(nothing))
        assertEquals(usual(night(420), sixWeeks() - (day - 3)), usual(night(420), sixWeeks() + (day - 3 to nothing)), "a night of no minutes at all is none")
    }

    @Test
    fun `of the marked days only those that tell the stage say whether they are what is usual`() {
        val unknown = SleepStageMinutes(null, null, null, null)
        fun marked(told: Int, of: Int) = (1..of).associate { back -> day - back to if (back <= told) ordinary(back) else unknown }
        val days = (1L..42L).map { day - it }.toSet()
        assertEquals(4, usual(night(420), marked(told = 28, of = 28), days).size, "four weeks of them are what is usual now")
        assertEquals(emptyMap(), usual(night(420), marked(told = 20, of = 30), days))
        val healthy = (29..38).associate { day - it to unknown }
        assertEquals(4, usual(night(420), marked(told = 28, of = 28) + healthy, days - healthy.keys).size, "nights that tell nothing don't stand for the others")
    }

    @Test
    fun `a stage is never usual for less than nothing nor for more than the night`() {
        for (asleep in 30..720 step 15) {
            val usual = usual(night(asleep, deep = asleep / 5, rem = asleep / 5))
            if (asleep >= 180) assertEquals(4, usual.size, "$asleep minutes")
            for ((stage, range) in usual) {
                assertTrue(range.first >= 0 && range.last <= asleep + 20 && range.first < range.last, "$stage in $asleep minutes: $range")
            }
        }
    }

    @Test
    fun `where the line of a stage ends below nothing, nothing is told of it`() {
        // Every night has a third of what goes past two hours, give or take a minute: with 100 minutes that would be 7 less than none.
        val nights = (1..42).associate { back -> (360 + back * 37 % 121).let { asleep -> day - back to night(asleep, rem = rem(asleep) + back % 3 - 1) } }
        assertEquals(setOf(DEEP, LIGHT, AWAKE), usual(night(100, deep = 60, rem = 5), nights).keys)
        assertTrue(REM in usual(night(150), nights))
    }

    @Test
    fun `sleeping more never makes less of a stage usual`() {
        // By chance the longer nights had less deep sleep here.
        val nights = (1..14).associate { back -> day - back to night(380 + back * 7, deep = 110 - back * 4) }
        val (short, long) = listOf(300, 560).map { asleep -> usual(night(asleep), nights).getValue(DEEP) }
        assertEquals((short.first + short.last) / 2.0, (long.first + long.last) / 2.0, 8.0, "$short and $long")
    }

    @Test
    fun `sleeping an hour more never makes more than an hour more of a stage usual`() {
        // The same nights: less deep sleep in the longer ones leaves them more light sleep than they are longer.
        val nights = (1..14).associate { back -> day - back to night(380 + back * 7, deep = 110 - back * 4) }
        val (short, long) = listOf(300, 560).map { asleep -> usual(night(asleep), nights).getValue(LIGHT) }
        assertEquals(260.0, (long.first + long.last) / 2.0 - (short.first + short.last) / 2.0, 1.0, "$short and $long")
    }

    @Test
    fun `few nights know a line less well than their mean, and the less the further from them`() {
        // Seven nights of 390 to 450 minutes along a line, four of them 24 minutes off it. By hand: sqrt(4 * 24 * 24 / (7 - 2)) = 21.47 minutes apart, over 0.8238
        // because the lowest and highest tenth are pulled in, 1.32 times as wide with so few, and 1.645 of that to each side: 56.6 minutes.
        val off = listOf(-24, 24, 0, 0, 0, 24, -24)
        val nights = off.withIndex().associate { (i, minutes) -> day - 1 - i to night(390 + 10 * i, deep = 85 + 5 * i + minutes) }
        assertEquals(43..157, usual(night(420), nights)[DEEP])
        assertEquals(51..179, usual(night(450), nights)[DEEP], "15 minutes more, and 1.13 times as wide")
    }

    @Test
    fun `nights all as long as each other tell of one as long, and nothing of a shorter one`() {
        val nights = (1..14).associate { back -> day - back to night(420, deep = 60 + back % 5 * 6) }
        val deep = usual(night(420), nights).getValue(DEEP)
        assertTrue(deep.first in 40..60 && deep.last in 84..104, "$deep")
        assertEquals(0..300, usual(night(300), nights)[DEEP], "any amount of it could be usual there")
    }

    @Test
    fun `about nine in ten common nights fall inside, as long as they come, and with a week of nights too`() {
        for (known in listOf(42, 14, 7)) for (asleep in listOf(270, 420, 540)) {
            val inside = (1..600).count { seed ->
                val chance = Random(seed)
                val gauss = chance.asJavaRandom()
                fun common(length: Int) = night(length, deep = (75 + 12 * gauss.nextGaussian()).roundToInt(), rem = (rem(length) + 15 * gauss.nextGaussian()).roundToInt().coerceAtLeast(0))
                val nights = (1..known).associate { day - it to common((420 + 40 * gauss.nextGaussian()).roundToInt()) }
                val tonight = common(asleep)
                usual(tonight, nights).place(REM, tonight.rem!!) == Position.WITHIN
            }
            assertTrue(inside in 510..570, "$inside of 600 with $known nights known, in one of $asleep minutes")
        }
    }

    @Test
    fun `the first and the last minute of what is usual are usual`() {
        assertEquals(listOf(Position.BELOW, Position.WITHIN, Position.WITHIN, Position.ABOVE), listOf(59, 60, 90, 91).map((60..90)::position))
    }

    @Test
    fun `what stood out goes from the furthest to the nearest, and the light sleep only when nothing else did`() {
        val usual = mapOf(DEEP to 60..90, LIGHT to 200..260, REM to 80..120, AWAKE to 0..40)
        fun stoodOut(deep: Int? = 75, light: Int? = 230, rem: Int? = 100, awake: Int? = 20) = NightStages(SleepStageMinutes(deep, light, rem, awake), usual).stoodOut
        assertEquals(emptyList(), stoodOut())
        assertEquals(emptyList(), stoodOut(deep = 56, light = 268, rem = 75, awake = 45), "just past the edge is no news")
        assertEquals(listOf(REM), stoodOut(rem = 74), "6 minutes past the edge of a range of 40")
        assertEquals(listOf(DEEP), stoodOut(deep = 95), "and 5 past one of 30")
        assertEquals(listOf(AWAKE, DEEP, REM), stoodOut(deep = 50, rem = 128, awake = 120), "80 minutes past 40, 10 past 30 and 8 past 40")
        assertEquals(listOf(LIGHT), stoodOut(light = 269))
        assertEquals(listOf(REM), stoodOut(light = 300, rem = 70), "less REM leaves more light sleep")
        assertEquals(emptyList(), stoodOut(deep = null, awake = null), "what isn't known stands nowhere")
        assertEquals(emptyList(), NightStages(SleepStageMinutes(0, 0, 0, 500), emptyMap()).stoodOut)
    }

    @Test
    fun `the history of the nights tells the stages of each, but for the marked days, and nothing without a night`() {
        val fever = (5L..12L).map { day - it }.toSet()
        val sick = night(420, deep = 0, rem = 0, awake = 200)
        val tonight = night(300)
        val nights = sixWeeks() + fever.associateWith { sick } + (day to tonight)
        val history = NightHistory(emptyMap(), emptyList(), emptyMap(), emptyList(), fever, stages = nights)
        assertEquals(NightStages(tonight, usual(tonight, nights, fever)), history.stagesOf(day))
        assertEquals(null, history.stagesOf(day + 1))
        assertEquals((0L..20L).map { day - it }.toSet(), history.since(day - 20).stages.keys)
    }
}
