package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.Readiness.Factor
import club.touchtech.openmemeband.protocol.activity.Readiness.Inputs
import club.touchtech.openmemeband.protocol.activity.Readiness.Level
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.usual
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ReadinessTest {
    /** Usual 50 ms, with nights 0.2 apart on the log scale. */
    private val hrvUsual = usual(NightMetric.HRV, 50.0, 0.2)
    private val restingUsual = usual(NightMetric.RESTING_HR, 55.0, 2.0)
    private val sleepUsual = usual(NightMetric.SLEEP_MINUTES, 440.0, 40.0)

    /** The HRV of a night [z] spreads from the usual. */
    private fun hrvAt(z: Double) = 50 * exp(0.2 * z)

    /** The time asleep that is worth [part]. */
    private fun sleptFor(part: Int) = 440 + 40 * (part - 75) / 25

    // --- parts ---

    @Test
    fun hrvPartIs75AtUsualAnd25PerSpread() {
        assertEquals(75, Readiness.hrvPart(50.0, hrvUsual))
        assertEquals(50, Readiness.hrvPart(hrvAt(-1.0), hrvUsual))
        assertEquals(100, Readiness.hrvPart(hrvAt(1.0), hrvUsual))
        assertEquals(25, Readiness.hrvPart(hrvAt(-2.0), hrvUsual))
        assertEquals(0, Readiness.hrvPart(hrvAt(-3.0), hrvUsual))
    }

    @Test
    fun hrvPartClamps() {
        assertEquals(0, Readiness.hrvPart(5.0, hrvUsual))
        assertEquals(100, Readiness.hrvPart(500.0, hrvUsual))
    }

    @Test
    fun higherRestingHrIsWorse() {
        assertEquals(75, Readiness.restingPart(55, restingUsual))
        assertEquals(50, Readiness.restingPart(57, restingUsual))
        assertEquals(100, Readiness.restingPart(53, restingUsual))
        assertEquals(0, Readiness.restingPart(70, restingUsual))
    }

    @Test
    fun sleepPartIs75AtTheUsualTimeAnd25PerSpread() {
        assertEquals(75, Readiness.sleepPart(440, sleepUsual))
        assertEquals(50, Readiness.sleepPart(400, sleepUsual))
        assertEquals(100, Readiness.sleepPart(480, sleepUsual))
        assertEquals(25, Readiness.sleepPart(360, sleepUsual))
        assertEquals(0, Readiness.sleepPart(200, sleepUsual))
        assertEquals(100, Readiness.sleepPart(700, sleepUsual))
        // The same six hours are a good night to one person and a poor one to another.
        assertEquals(100, Readiness.sleepPart(360, usual(NightMetric.SLEEP_MINUTES, 320.0, 40.0)))
    }

    @Test
    fun formPartForgivesModerateNegative() {
        assertEquals(100, Readiness.formPart(0.25))
        assertEquals(100, Readiness.formPart(0.0))
        assertEquals(100, Readiness.formPart(-0.10))
        assertEquals(85, Readiness.formPart(-0.20))
        assertEquals(70, Readiness.formPart(-0.30))
        assertEquals(35, Readiness.formPart(-0.45))
        assertEquals(0, Readiness.formPart(-0.60))
        assertEquals(0, Readiness.formPart(-1.5))
    }

    @Test
    fun recoveryPartFallsOverThreeDays() {
        assertEquals(100, Readiness.recoveryPart(0.0))
        assertEquals(100, Readiness.recoveryPart(-4.0))
        assertEquals(50, Readiness.recoveryPart(36.0))
        assertEquals(0, Readiness.recoveryPart(96.0))
    }

    @Test
    fun recoveryRunsDownFromTheHourItCame() {
        val came = 1_766_500_000L
        assertEquals(12.0, Readiness.recoveryLeft(12, came, came))
        assertEquals(9.5, Readiness.recoveryLeft(12, came, came + 9_000))
        assertEquals(0.0, Readiness.recoveryLeft(12, came, came + 90_000))
        assertEquals(12.0, Readiness.recoveryLeft(12, came, came - 3_600), "a clock put back gives no hours that the band didn't")
    }

    @Test
    fun recoveryIsToldInWholeHoursAndAnHourBegunCounts() {
        assertEquals(12, Readiness.recoveryShown(12.0))
        assertEquals(12, Readiness.recoveryShown(11.01))
        assertEquals(1, Readiness.recoveryShown(0.01))
        assertNull(Readiness.recoveryShown(0.0), "over")
    }

    // --- weighting ---

    @Test
    fun weightsAllFourInputs() {
        val s = assertNotNull(
            Readiness.score(Inputs(hrvAt(0.0), hrvUsual, sleptFor(60), sleepUsual, restingHr = 57, restingUsual = restingUsual, formShare = -0.20)),
        )
        // (75·40 + 60·25 + 50·15 + 85·20) / 100 = 69.5 → 70
        assertEquals(70, s.value)
        assertEquals(Level.READY, s.level)
        assertEquals(listOf(Factor.HRV, Factor.SLEEP, Factor.RESTING_HR, Factor.LOAD), s.parts.map { it.factor })
        assertEquals(listOf(40, 25, 15, 20), s.parts.map { it.weight })
    }

    @Test
    fun missingInputsRenormalise() {
        // HRV 75 and sleep 40 only: (75·40 + 40·25) / 65 = 61.5 → 62.
        val s = assertNotNull(Readiness.score(Inputs(hrvAt(0.0), hrvUsual, sleptFor(40), sleepUsual)))
        assertEquals(62, s.value)
        assertEquals(Level.STEADY, s.level)
        assertEquals(2, s.parts.size)
    }

    @Test
    fun hrvAloneIsEnough() {
        val s = assertNotNull(Readiness.score(Inputs(hrvAt(-2.0), hrvUsual)))
        assertEquals(25, s.value)
        assertEquals(Level.TAKE_IT_EASY, s.level)
    }

    @Test
    fun noHrvOrUsualMeansNoScore() {
        assertNull(Readiness.score(Inputs(null, hrvUsual, sleptFor(90), sleepUsual)))
        assertNull(Readiness.score(Inputs(50.0, null, sleptFor(90), sleepUsual)))
        assertNull(Readiness.score(Inputs(0.0, hrvUsual, sleptFor(90), sleepUsual)))
    }

    @Test
    fun restingHrAndSleepNeedTheirUsual() {
        val s = assertNotNull(Readiness.score(Inputs(hrvAt(0.0), hrvUsual, sleepMinutes = 200, restingHr = 80)))
        assertEquals(listOf(Factor.HRV), s.parts.map { it.factor })
        assertEquals(listOf(Factor.HRV), assertNotNull(Readiness.score(Inputs(hrvAt(0.0), hrvUsual, sleepUsual = sleepUsual, restingUsual = restingUsual))).parts.map { it.factor })
    }

    @Test
    fun whatIsLeftOutTakesNoPartButHrvAlwaysDoes() {
        val all = Inputs(hrvAt(0.0), hrvUsual, sleptFor(40), sleepUsual, restingHr = 57, restingUsual = restingUsual, formShare = 0.0, recoveryHours = 10.0)
        fun parts(vararg out: Factor) = assertNotNull(Readiness.score(all.without(out.toSet()))).parts.map { it.factor }
        assertEquals(listOf(Factor.HRV, Factor.RESTING_HR, Factor.LOAD), parts(Factor.SLEEP))
        assertEquals(listOf(Factor.HRV, Factor.SLEEP, Factor.LOAD), parts(Factor.RESTING_HR))
        assertEquals(listOf(Factor.HRV, Factor.SLEEP, Factor.RESTING_HR), parts(Factor.LOAD))
        assertEquals(listOf(Factor.HRV, Factor.SLEEP, Factor.RESTING_HR, Factor.LOAD), parts(Factor.HRV))
    }

    @Test
    fun formBeatsRecoveryHours() {
        val withForm = assertNotNull(Readiness.score(Inputs(hrvAt(0.0), hrvUsual, formShare = 0.0, recoveryHours = 72.0)))
        assertEquals(100, withForm.parts.single { it.factor == Factor.LOAD }.score)
        val withoutForm = assertNotNull(Readiness.score(Inputs(hrvAt(0.0), hrvUsual, recoveryHours = 72.0)))
        assertEquals(0, withoutForm.parts.single { it.factor == Factor.LOAD }.score)
    }

    @Test
    fun levels() {
        assertEquals(Level.READY, Readiness.level(100))
        assertEquals(Level.READY, Readiness.level(70))
        assertEquals(Level.STEADY, Readiness.level(69))
        assertEquals(Level.STEADY, Readiness.level(50))
        assertEquals(Level.TAKE_IT_EASY, Readiness.level(49))
        assertEquals(Level.TAKE_IT_EASY, Readiness.level(0))
    }

    // --- reason ---

    @Test
    fun noReasonWhenEverythingIsFine() {
        val s = assertNotNull(Readiness.score(Inputs(hrvAt(0.5), hrvUsual, sleptFor(80), sleepUsual, restingHr = 55, restingUsual = restingUsual, formShare = 0.0)))
        assertNull(s.reason)
    }

    @Test
    fun reasonIsThePartThatCostTheMostPoints() {
        // HRV 50 costs 50·40 = 2000; sleep 15 costs 85·25 = 2125.
        val s = assertNotNull(Readiness.score(Inputs(hrvAt(-1.0), hrvUsual, sleptFor(15), sleepUsual)))
        assertEquals(Factor.SLEEP, s.reason)
        // Sleep 55 costs only 45·25 = 1125 but HRV 25 costs 75·40 = 3000.
        val t = assertNotNull(Readiness.score(Inputs(hrvAt(-2.0), hrvUsual, sleptFor(55), sleepUsual)))
        assertEquals(Factor.HRV, t.reason)
        // Sleep 25 lost more points than HRV 50, but weighs less: 75·25 = 1875.
        assertEquals(Factor.HRV, assertNotNull(Readiness.score(Inputs(hrvAt(-1.0), hrvUsual, sleptFor(25), sleepUsual))).reason)
    }

    @Test
    fun reasonCanBeRestingHrOrLoad() {
        val rhr = assertNotNull(Readiness.score(Inputs(hrvAt(0.0), hrvUsual, sleptFor(80), sleepUsual, restingHr = 62, restingUsual = restingUsual)))
        assertEquals(Factor.RESTING_HR, rhr.reason)
        val load = assertNotNull(Readiness.score(Inputs(hrvAt(0.0), hrvUsual, sleptFor(80), sleepUsual, formShare = -0.5)))
        assertEquals(Factor.LOAD, load.reason)
    }

    @Test
    fun aMildlyLowPartIsNotAReason() {
        // HRV at 60 costs the most, but 60 isn't low enough to name.
        val s = assertNotNull(Readiness.score(Inputs(hrvAt(-0.6), hrvUsual, sleptFor(90), sleepUsual)))
        assertEquals(60, s.parts.first().score)
        assertNull(s.reason)
        // At 55 it is.
        assertEquals(Factor.HRV, assertNotNull(Readiness.score(Inputs(hrvAt(-0.8), hrvUsual, sleptFor(90), sleepUsual))).reason)
    }
}
