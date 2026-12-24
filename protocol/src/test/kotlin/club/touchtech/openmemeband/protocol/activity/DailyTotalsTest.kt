package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DailyTotalsTest {
    @Test
    fun normalDayPrefersSummaryAndLiveOverInflatedMinuteSum() {
        val summary = DailyTotals.SummaryCounters(steps = 8_000, activeKcal = 618, stepsBand = 8_000, kcalBand = 618)
        val resolved = DailyTotals.resolve(minuteSteps = 8_000, minuteKcal = 734, minuteKcalFloor = 514, summary = summary)
        assertEquals(8_000, resolved.steps)
        assertEquals(618, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)

        val withLive = resolved.withLive(RealtimeStats(steps = 8_025, calories = 620, heartRate = 72, standingHours = 10))
        assertEquals(8_025, withLive.steps)
        assertEquals(618, withLive.activeKcal)
        assertFalse(withLive.activeKcalEstimated)
    }

    @Test
    fun normalDayWithoutSummaryKeepsMinuteEstimateOverLiveCalories() {
        val resolved = DailyTotals.resolve(minuteSteps = 8_000, minuteKcal = 734, minuteKcalFloor = 514, summary = null)
        assertEquals(734, resolved.activeKcal)
        assertTrue(resolved.activeKcalEstimated)

        val withLive = resolved.withLive(RealtimeStats(steps = 8_025, calories = 618, heartRate = null, standingHours = null))
        assertEquals(8_025, withLive.steps)
        assertEquals(734, withLive.activeKcal)
        assertTrue(withLive.activeKcalEstimated)
    }

    @Test
    fun liveCaloriesAboveTheBandsOwnFigureAreIgnored() {
        // Band 10, 2026-12-16: summary and band face 453 kcal, live 8/47 stream 549 kcal at the same steps.
        val summary = DailyTotals.SummaryCounters(steps = 3_833, activeKcal = 453, stepsBand = 3_833, kcalBand = 453)
        val resolved = DailyTotals.resolve(minuteSteps = 3_833, minuteKcal = 452, minuteKcalFloor = 304, summary = summary)
        val withLive = resolved.withLive(RealtimeStats(steps = 3_833, calories = 549, heartRate = 80, standingHours = 5))
        assertEquals(453, withLive.activeKcal)
        assertFalse(withLive.activeKcalEstimated)
        assertEquals(3_833, withLive.steps)
    }

    @Test
    fun liveCaloriesStandInAsAnEstimateOnADayWithNoneStored() {
        val withLive = DailyTotals.DailyActivity.EMPTY.withLive(RealtimeStats(steps = 40, calories = 3, heartRate = null, standingHours = null))
        assertEquals(3, withLive.activeKcal)
        assertTrue(withLive.activeKcalEstimated)
        assertEquals(40, withLive.steps)
    }

    @Test
    fun alreadyOverwrittenSummaryAfterMidDayResetRecoversFromMinutes() {
        // Watch reset mid-day before offset tracking existed: summary was overwritten to 15 kcal / 200 steps,
        // while minutes still holds pre-reset + post-reset activity.
        val summary = DailyTotals.SummaryCounters(steps = 200, activeKcal = 15)
        val resolved = DailyTotals.resolve(minuteSteps = 5_200, minuteKcal = 468, minuteKcalFloor = 268, summary = summary)
        assertEquals(5_200, resolved.steps)
        assertEquals(468, resolved.activeKcal)
        assertTrue(resolved.activeKcalEstimated)

        // Live stats from the reset watch must NOT drop calories back to 15; steps tick up by the unsynced delta.
        val withLive = resolved.withLive(RealtimeStats(steps = 220, calories = 17, heartRate = 75, standingHours = 1))
        assertEquals(5_220, withLive.steps)
        assertEquals(468, withLive.activeKcal)
    }

    @Test
    fun resetBeforeAnySummarySyncedDoesNotDropToPostResetLive() {
        val resolved = DailyTotals.resolve(minuteSteps = 5_000, minuteKcal = 450, minuteKcalFloor = 260, summary = null)
        val withLive = resolved.withLive(RealtimeStats(steps = 200, calories = 15, heartRate = null, standingHours = null))
        assertEquals(5_000, withLive.steps)
        assertEquals(450, withLive.activeKcal)
    }

    @Test
    fun steplessWorkoutResetDetectedByCalorieFloor() {
        // Stationary bike before reset (370 kcal over 45 min -> floor 325, almost no steps),
        // then watch reset to 15 kcal / 50 steps.
        val summary = DailyTotals.SummaryCounters(steps = 50, activeKcal = 15)
        val resolved = DailyTotals.resolve(minuteSteps = 100, minuteKcal = 385, minuteKcalFloor = 325, summary = summary)
        assertEquals(385, resolved.activeKcal)

        val withLive = resolved.withLive(RealtimeStats(steps = 50, calories = 15, heartRate = null, standingHours = null))
        assertEquals(385, withLive.activeKcal)
    }

    @Test
    fun mergeSummaryAccumulatesAcrossOneAndTwoResetsWithoutDoubleCounting() {
        val before = DailyTotals.SummaryCounters(steps = 5_000, activeKcal = 420, stepsBand = 5_000, kcalBand = 420)

        // First sync after reset: watch reports 200 steps, 15 kcal.
        val afterReset = DailyTotals.mergeSummary(before, newSteps = 200, newKcal = 15)
        assertTrue(afterReset.reset)
        assertEquals(5_000, afterReset.stepsOffset)
        assertEquals(200, afterReset.stepsBand)
        assertEquals(5_200, afterReset.steps)
        assertEquals(420, afterReset.kcalOffset)
        assertEquals(15, afterReset.kcalBand)
        assertEquals(435, afterReset.activeKcal)

        // Subsequent sync in the same post-reset session: watch reports 600 steps, 50 kcal.
        val next = DailyTotals.mergeSummary(
            DailyTotals.SummaryCounters(
                steps = afterReset.steps,
                activeKcal = afterReset.activeKcal,
                stepsOffset = afterReset.stepsOffset,
                stepsBand = afterReset.stepsBand,
                kcalOffset = afterReset.kcalOffset,
                kcalBand = afterReset.kcalBand,
            ),
            newSteps = 600,
            newKcal = 50,
        )
        assertFalse(next.reset)
        assertEquals(5_000, next.stepsOffset)
        assertEquals(600, next.stepsBand)
        assertEquals(5_600, next.steps)
        assertEquals(420, next.kcalOffset)
        assertEquals(50, next.kcalBand)
        assertEquals(470, next.activeKcal)

        // Live stats during the post-reset session tick smoothly on top of the offset.
        val summary = DailyTotals.SummaryCounters(
            steps = next.steps,
            activeKcal = next.activeKcal,
            stepsOffset = next.stepsOffset,
            stepsBand = next.stepsBand,
            kcalOffset = next.kcalOffset,
            kcalBand = next.kcalBand,
        )
        val resolved = DailyTotals.resolve(minuteSteps = 5_600, minuteKcal = 540, minuteKcalFloor = 330, summary = summary)
        assertEquals(470, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)

        val live = resolved.withLive(RealtimeStats(steps = 640, calories = 55, heartRate = 80, standingHours = 2))
        assertEquals(5_640, live.steps)
        assertEquals(470, live.activeKcal)

        // A second reset on the same day accumulates again.
        val secondReset = DailyTotals.mergeSummary(summary, newSteps = 30, newKcal = 3)
        assertTrue(secondReset.reset)
        assertEquals(5_600, secondReset.stepsOffset)
        assertEquals(5_630, secondReset.steps)
        assertEquals(470, secondReset.kcalOffset)
        assertEquals(473, secondReset.activeKcal)
    }

    @Test
    fun liveAfterResetBeforeSyncAddsPostResetCounterOnTopOfStoredSummary() {
        val summary = DailyTotals.SummaryCounters(steps = 5_000, activeKcal = 420, stepsBand = 5_000, kcalBand = 420)
        val resolved = DailyTotals.resolve(minuteSteps = 5_000, minuteKcal = 490, minuteKcalFloor = 300, summary = summary)

        // Watch just reset and streamed live stats before the post-reset sync completes.
        val live = resolved.withLive(RealtimeStats(steps = 200, calories = 15, heartRate = 70, standingHours = 1))
        assertEquals(5_200, live.steps)
        assertEquals(420, live.activeKcal)
        assertFalse(live.activeKcalEstimated)
    }

    @Test
    fun minorCalorieWobbleWhileStepsGrowIsNotTreatedAsReset() {
        val prev = DailyTotals.SummaryCounters(steps = 1_000, activeKcal = 80, stepsBand = 1_000, kcalBand = 80)
        val merged = DailyTotals.mergeSummary(prev, newSteps = 1_200, newKcal = 79)
        assertFalse(merged.reset)
        assertEquals(0, merged.kcalOffset)
        assertEquals(80, merged.activeKcal)
        assertEquals(1_200, merged.steps)
    }

    @Test
    fun smallSyncOrderStepLeadDoesNotInvalidateSummary() {
        // User walked 25 steps during sync between summary and details fetch.
        val summary = DailyTotals.SummaryCounters(steps = 8_000, activeKcal = 618, stepsBand = 8_000, kcalBand = 618)
        val resolved = DailyTotals.resolve(minuteSteps = 8_025, minuteKcal = 736, minuteKcalFloor = 515, summary = summary)
        assertEquals(8_025, resolved.steps)
        assertEquals(618, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)
    }

    @Test
    fun minorCalorieWobbleWhileStepsFlatDoesNotTriggerResetOrDoubleLive() {
        // Sitting still while band recalculates calories down by 1 kcal must not bank an offset.
        val prev = DailyTotals.SummaryCounters(steps = 1_200, activeKcal = 99, stepsBand = 1_200, kcalBand = 99)
        val merged = DailyTotals.mergeSummary(prev, newSteps = 1_200, newKcal = 98)
        assertFalse(merged.reset)
        assertEquals(0, merged.kcalOffset)
        assertEquals(0, merged.stepsOffset)
        assertEquals(99, merged.activeKcal)

        // Same for a 1 kcal rounding difference between synced summary and live 8/47 counters.
        val summary = DailyTotals.SummaryCounters(steps = 6_000, activeKcal = 524, stepsBand = 6_000, kcalBand = 524)
        val resolved = DailyTotals.resolve(minuteSteps = 6_000, minuteKcal = 622, minuteKcalFloor = 557, summary = summary)
        val withLive = resolved.withLive(RealtimeStats(steps = 6_000, calories = 523, heartRate = 72, standingHours = 8))
        assertEquals(6_000, withLive.steps)
        assertEquals(524, withLive.activeKcal)
    }

    @Test
    fun activeDayWhereMinuteKcalFloorExceedsBandSummaryStillPrefersBandSummaryAndLive() {
        // High-burn workout minutes can push even sum(max(0, k - 1)) above the band's real active kcal.
        val summary = DailyTotals.SummaryCounters(steps = 6_000, activeKcal = 523, stepsBand = 6_000, kcalBand = 523)
        val resolved = DailyTotals.resolve(minuteSteps = 6_000, minuteKcal = 622, minuteKcalFloor = 557, summary = summary)
        assertEquals(523, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)

        val withLive = resolved.withLive(RealtimeStats(steps = 6_010, calories = 523, heartRate = 74, standingHours = 8))
        assertEquals(523, withLive.activeKcal)
        assertFalse(withLive.activeKcalEstimated)
    }

    @Test
    fun moderateSyncLagDoesNotFallBackToInflatedMinuteCalories() {
        // Summary synced earlier (470 kcal / 5,200 steps), then minutes synced up to 6,000 steps.
        val summary = DailyTotals.SummaryCounters(steps = 5_200, activeKcal = 470, stepsBand = 5_200, kcalBand = 470)
        val resolved = DailyTotals.resolve(minuteSteps = 6_000, minuteKcal = 622, minuteKcalFloor = 557, summary = summary)
        assertEquals(470, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)

        // Calories stay on the synced summary (the next sync brings 523), never the inflated 622.
        val withLive = resolved.withLive(RealtimeStats(steps = 6_000, calories = 523, heartRate = 70, standingHours = 8))
        assertEquals(470, withLive.activeKcal)
    }

    @Test
    fun storedFalseOffsetIsIgnoredWhenResolvingAndWithLive() {
        // A row written before the fix: 96 kcal banked by a false reset, band now at 439 -> stored 535.
        val summary = DailyTotals.SummaryCounters(
            steps = 7_500, activeKcal = 535, stepsOffset = 1_500, stepsBand = 6_000, kcalOffset = 96, kcalBand = 439,
        )
        val resolved = DailyTotals.resolve(minuteSteps = 6_000, minuteKcal = 520, minuteKcalFloor = 400, summary = summary)
        assertEquals(6_000, resolved.steps)
        assertEquals(439, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)

        val withLive = resolved.withLive(RealtimeStats(steps = 6_020, calories = 441, heartRate = 70, standingHours = 6))
        assertEquals(6_020, withLive.steps)
        assertEquals(439, withLive.activeKcal)
    }

    @Test
    fun calorieOnlyZeroWhileStepsHoldIsNotAReset() {
        val prev = DailyTotals.SummaryCounters(steps = 1_500, activeKcal = 96, stepsBand = 1_500, kcalBand = 96)
        val merged = DailyTotals.mergeSummary(prev, newSteps = 1_520, newKcal = 0)
        assertFalse(merged.reset)
        assertEquals(0, merged.kcalOffset)
        assertEquals(96, merged.activeKcal)
        assertEquals(1_520, merged.steps)
    }

    @Test
    fun realResetWithFewPreResetStepsKeepsItsCaloriesWhenTheFloorShowsThem() {
        // Stationary bike before the reset: 30 steps, 300 kcal. The band restarts and counts 40 steps / 20 kcal.
        val stored = DailyTotals.SummaryCounters(
            steps = 70, activeKcal = 320, stepsOffset = 30, stepsBand = 40, kcalOffset = 300, kcalBand = 20,
        )
        val resolved = DailyTotals.resolve(minuteSteps = 70, minuteKcal = 360, minuteKcalFloor = 290, summary = stored)
        assertTrue(resolved.activeKcal!! >= 320)
    }

    private fun DailyTotals.MergedCounters.stored() =
        DailyTotals.SummaryCounters(steps, activeKcal, stepsOffset, stepsBand, kcalOffset, kcalBand)

    @Test
    fun transientZeroAfterReconnectIsIgnoredOnceBandResumesItsRealCount() {
        // Morning: 1,500 steps / 96 kcal synced. Right after a reconnect the band sends a zero summary.
        val morning = DailyTotals.SummaryCounters(steps = 1_500, activeKcal = 96, stepsBand = 1_500, kcalBand = 96)
        val zero = DailyTotals.mergeSummary(morning, newSteps = 0, newKcal = 0)
        assertTrue(zero.reset)
        assertEquals(96, zero.activeKcal)

        // In the window before the next summary, live steps resume at the real count: no doubling.
        val window = DailyTotals.resolve(minuteSteps = 1_500, minuteKcal = 100, minuteKcalFloor = 70, summary = zero.stored())
        val live = window.withLive(RealtimeStats(steps = 1_510, calories = 150, heartRate = 70, standingHours = 2))
        assertEquals(1_510, live.steps)
        assertEquals(96, live.activeKcal)

        // Next sync: the band is back on its real count, which already includes the morning. The stored
        // offsets stay, but resolving against the day's minutes sets them aside.
        val resumed = DailyTotals.mergeSummary(zero.stored(), newSteps = 6_000, newKcal = 439)
        assertFalse(resumed.reset)
        assertEquals(1_500, resumed.stepsOffset)
        val resolved = DailyTotals.resolve(minuteSteps = 5_980, minuteKcal = 445, minuteKcalFloor = 300, summary = resumed.stored())
        assertEquals(6_000, resolved.steps)
        assertEquals(439, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)
    }

    @Test
    fun realResetSurvivesASummaryThatArrivesBeforeItsMinutes() {
        // Morning 1,500 steps / 96 kcal, then a genuine reset (200 / 15).
        val morning = DailyTotals.SummaryCounters(steps = 1_500, activeKcal = 96, stepsBand = 1_500, kcalBand = 96)
        val afterReset = DailyTotals.mergeSummary(morning, newSteps = 200, newKcal = 15)
        assertTrue(afterReset.reset)

        // A later sync fetches the summary (4,000 / 300) before the minutes that cover it.
        val later = DailyTotals.mergeSummary(afterReset.stored(), newSteps = 4_000, newKcal = 300)
        assertEquals(1_500, later.stepsOffset)
        assertEquals(96, later.kcalOffset)

        // Once the minutes catch up they show the morning on top of the band's count: the offset is real.
        val resolved = DailyTotals.resolve(minuteSteps = 5_500, minuteKcal = 450, minuteKcalFloor = 290, summary = later.stored())
        assertEquals(5_500, resolved.steps)
        assertEquals(396, resolved.activeKcal)
    }

    @Test
    fun realResetKeepsItsOffsetsWhenMinutesHoldPreResetActivity() {
        val before = DailyTotals.SummaryCounters(steps = 5_000, activeKcal = 420, stepsBand = 5_000, kcalBand = 420)
        val afterReset = DailyTotals.mergeSummary(before, newSteps = 200, newKcal = 15)
        assertTrue(afterReset.reset)
        val later = DailyTotals.mergeSummary(afterReset.stored(), newSteps = 6_000, newKcal = 450)
        val resolved = DailyTotals.resolve(minuteSteps = 11_000, minuteKcal = 950, minuteKcalFloor = 700, summary = later.stored())
        assertEquals(11_000, resolved.steps)
        assertEquals(870, resolved.activeKcal)
    }

    @Test
    fun falseOffsetStaysIgnoredWhileMinutesRunAheadOfTheBandDuringASync() {
        // 1,500 steps / 96 kcal banked by a false reset. The wearer walks during a sync, so fresh minute
        // records run a few hundred steps ahead of the band's summary.
        val stored = DailyTotals.SummaryCounters(
            steps = 7_500, activeKcal = 538, stepsOffset = 1_500, stepsBand = 6_000, kcalOffset = 96, kcalBand = 442,
        )
        val resolved = DailyTotals.resolve(minuteSteps = 6_300, minuteKcal = 525, minuteKcalFloor = 405, summary = stored)
        assertEquals(442, resolved.activeKcal)
        assertEquals(6_300, resolved.steps)
    }

    @Test
    fun resetAfterALowStepWorkoutIsStillAResetOnceStepsRecover() {
        // Stationary bike: 100 steps / 300 kcal. Reset, then 200 steps / 20 kcal walked before the sync.
        assertTrue(DailyTotals.isReset(prevSteps = 100, prevKcal = 300, newSteps = 200, newKcal = 20))
        val prev = DailyTotals.SummaryCounters(steps = 100, activeKcal = 300, stepsBand = 100, kcalBand = 300)
        val merged = DailyTotals.mergeSummary(prev, newSteps = 200, newKcal = 20)
        val resolved = DailyTotals.resolve(minuteSteps = 300, minuteKcal = 330, minuteKcalFloor = 280, summary = merged.stored())
        assertEquals(320, resolved.activeKcal)
    }

    @Test
    fun stationaryWorkoutOffsetSurvivesALaterActiveAfternoon() {
        // Banked 30 steps / 200 kcal; the afternoon brings the band to 3,000 steps / 300 kcal.
        val stored = DailyTotals.SummaryCounters(
            steps = 3_030, activeKcal = 500, stepsOffset = 30, stepsBand = 3_000, kcalOffset = 200, kcalBand = 300,
        )
        val resolved = DailyTotals.resolve(minuteSteps = 3_030, minuteKcal = 540, minuteKcalFloor = 420, summary = stored)
        assertEquals(500, resolved.activeKcal)
    }

    @Test
    fun stepslessWorkoutOffsetSurvivesALargerPostResetWorkout() {
        // 30 steps / 300 kcal on a bike, real reset, then 40 steps / 450 kcal: minutes floor 650.
        val stored = DailyTotals.SummaryCounters(
            steps = 70, activeKcal = 750, stepsOffset = 30, stepsBand = 40, kcalOffset = 300, kcalBand = 450,
        )
        val resolved = DailyTotals.resolve(minuteSteps = 70, minuteKcal = 800, minuteKcalFloor = 650, summary = stored)
        assertEquals(750, resolved.activeKcal)
    }

    @Test
    fun bandAtZeroNeverCoversBankedOffsets() {
        // Light morning (100 steps / 25 kcal, floor 0), then the band reads 0 / 0.
        assertFalse(
            DailyTotals.offsetsAreFalse(
                stepsBand = 0, kcalBand = 0, stepsOffset = 100, kcalOffset = 25,
                minuteSteps = 100, minuteKcal = 10, minuteKcalFloor = 0,
            ),
        )
    }

    /** What band [number] counted of a day, without a reset or after one. */
    private fun counted(number: Int, steps: Int, kcal: Int, stepsBefore: Int = 0, kcalBefore: Int = 0) =
        DailyTotals.SummaryCounters(stepsBefore + steps, kcalBefore + kcal, stepsBefore, steps, kcalBefore, kcal, band = number)

    /** The day as the store has it: the counters of the band that synced last, the largest total of all, and what the others counted. */
    private fun day(last: DailyTotals.SummaryCounters, vararg others: DailyTotals.SummaryCounters) = last.copy(
        steps = (others.toList() + last).maxOf { it.steps!! },
        activeKcal = (others.toList() + last).maxOf { it.activeKcal!! },
        others = others.toList(),
    )

    private fun live(band: Int, steps: Int?, kcal: Int? = null) = RealtimeStats(steps, kcal, heartRate = null, standingHours = null, band = band)

    @Test
    fun aBandLeftOnTheDeskAddsOnlyWhatItSaw() {
        val worn = counted(1, 8_000, 400)
        val desk = counted(2, 12, 0)
        for (day in listOf(day(desk, worn), day(worn, desk))) {
            val resolved = DailyTotals.resolve(minuteSteps = 8_012, minuteKcal = 470, minuteKcalFloor = 300, summary = day)
            assertEquals(8_012, resolved.steps, "last was ${day.band}")
            assertEquals(400, resolved.activeKcal, "last was ${day.band}")
            assertFalse(resolved.activeKcalEstimated)
        }
    }

    @Test
    fun bandsWornOneAfterTheOtherAddUp() {
        val resolved = DailyTotals.resolve(minuteSteps = 8_000, minuteKcal = 470, minuteKcalFloor = 300, summary = day(counted(2, 6_000, 300), counted(1, 2_000, 100)))
        assertEquals(8_000, resolved.steps)
        assertEquals(400, resolved.activeKcal)
    }

    @Test
    fun bandsWornTogetherAreNotCountedTwice() {
        // Each minute keeps the larger count, so the minutes hold a little more than either band.
        val both = DailyTotals.resolve(minuteSteps = 8_050, minuteKcal = 470, minuteKcalFloor = 300, summary = day(counted(2, 7_900, 390), counted(1, 8_000, 400)))
        assertEquals(8_050, both.steps)
        assertEquals(402, both.activeKcal)
        // Both on for half of what each one counted.
        val partly = DailyTotals.resolve(minuteSteps = 7_500, minuteKcal = 430, minuteKcalFloor = 280, summary = day(counted(2, 5_000, 250), counted(1, 5_000, 250)))
        assertEquals(7_500, partly.steps)
        assertEquals(375, partly.activeKcal)
    }

    @Test
    fun aDayDoesNotDependOnWhichOfTwoEqualBandsSyncedLast() {
        val one = counted(1, 5_000, 200)
        val two = counted(2, 5_000, 300)
        for (day in listOf(day(one, two), day(two, one))) {
            val resolved = DailyTotals.resolve(minuteSteps = 7_500, minuteKcal = 430, minuteKcalFloor = 280, summary = day)
            assertEquals(400, resolved.activeKcal, "last was ${day.band}")
        }
    }

    @Test
    fun aRideWithNoStepsOnTheOtherBandShowsInTheMinutes() {
        val day = day(counted(1, 6_000, 300), counted(2, 0, 250))
        val alone = DailyTotals.resolve(minuteSteps = 6_000, minuteKcal = 560, minuteKcalFloor = 470, summary = day)
        assertEquals(560, alone.activeKcal)
        assertTrue(alone.activeKcalEstimated)
        // The same ride on both wrists: the first band's count already has it.
        val together = DailyTotals.resolve(minuteSteps = 6_000, minuteKcal = 350, minuteKcalFloor = 290, summary = day)
        assertEquals(300, together.activeKcal)
        assertFalse(together.activeKcalEstimated)
    }

    @Test
    fun aDayHasNoFewerCaloriesThanAnyOneBandCounted() {
        // Both saw the same walk, and only the second one a ride, which makes hardly any steps.
        val day = day(counted(1, 6_000, 300), counted(2, 5_900, 500))
        val resolved = DailyTotals.resolve(minuteSteps = 6_000, minuteKcal = 560, minuteKcalFloor = 470, summary = day)
        assertEquals(500, resolved.activeKcal)
        assertFalse(resolved.activeKcalEstimated)
    }

    @Test
    fun aTotalThatAnImportKnewStaysAboveEveryBands() {
        val day = day(counted(2, 12, 0), counted(1, 8_000, 400)).copy(steps = 9_000, activeKcal = 450)
        val resolved = DailyTotals.resolve(minuteSteps = 8_012, minuteKcal = 470, minuteKcalFloor = 300, summary = day)
        assertEquals(9_000, resolved.steps)
        assertEquals(450, resolved.activeKcal)
    }

    @Test
    fun aDayWithNoMinutesHasTheCountOfTheBandThatSawMost() {
        val resolved = DailyTotals.resolve(null, null, null, day(counted(2, 12, 1), counted(1, 8_000, 400)))
        assertEquals(8_000, resolved.steps)
        assertEquals(400, resolved.activeKcal)
    }

    @Test
    fun liveStepsOfOneBandAddToWhatOnlyTheOtherSaw() {
        val resolved = DailyTotals.resolve(minuteSteps = 8_012, minuteKcal = 470, minuteKcalFloor = 300, summary = day(counted(2, 12, 0), counted(1, 8_000, 400)))
        assertEquals(8_040, resolved.withLive(live(2, 40)).steps)
        assertEquals(400, resolved.withLive(live(2, 40, kcal = 2)).activeKcal)
        assertEquals(8_012, resolved.withLive(live(2, null)).steps)
    }

    @Test
    fun liveStepsOfABandThatHasNotSyncedSinceAddOnlyWhatIsNew() {
        // The first band is back on the wrist, 100 steps after its last sync; the other one synced in between.
        val resolved = DailyTotals.resolve(minuteSteps = 8_000, minuteKcal = 470, minuteKcalFloor = 300, summary = day(counted(2, 3_000, 150), counted(1, 5_000, 250)))
        assertEquals(8_100, resolved.withLive(live(1, 5_100)).steps)
        // Of a band never read that day nobody knows how much the others saw too.
        val alone = DailyTotals.resolve(minuteSteps = 3_000, minuteKcal = 170, minuteKcalFloor = 100, summary = counted(1, 3_000, 150))
        assertEquals(3_000, alone.withLive(live(2, 40)).steps)
        assertEquals(6_000, alone.withLive(live(2, 6_000)).steps)
    }

    @Test
    fun aDayThatOnlyTheSecondBandSawGoesOnWithItsOwnCount() {
        // It started over at midday, with 5,000 steps counted.
        val resolved = DailyTotals.resolve(
            minuteSteps = 7_000, minuteKcal = 410, minuteKcalFloor = 270, summary = counted(2, 2_000, 100, stepsBefore = 5_000, kcalBefore = 250),
        )
        assertEquals(7_500, resolved.withLive(live(2, 2_500)).steps)
    }

    @Test
    fun stepsThatOnlyTheMinutesHaveAreNotTheOtherBands() {
        // The first band's total is from before its last 1,000 steps, which its minutes do have.
        val resolved = DailyTotals.resolve(minuteSteps = 4_000, minuteKcal = 230, minuteKcalFloor = 150, summary = day(counted(1, 2_000, 100), counted(2, 1_000, 50)))
        assertEquals(4_000, resolved.steps)
        assertEquals(4_050, resolved.withLive(live(1, 3_050)).steps)
    }

    @Test
    fun aResetOfOneBandIsToldFromTheMinutesTheOtherLeaves() {
        // A zero just after a reconnect had banked the first band's 5,000: its counter then went on from there.
        val falseReset = counted(1, 5_100, 255, stepsBefore = 5_000, kcalBefore = 250)
        for (day in listOf(day(falseReset, counted(2, 3_000, 150)), day(counted(2, 3_000, 150), falseReset))) {
            val resolved = DailyTotals.resolve(minuteSteps = 8_100, minuteKcal = 480, minuteKcalFloor = 300, summary = day)
            assertEquals(8_100, resolved.steps, "last was ${day.band}")
            assertEquals(405, resolved.activeKcal, "last was ${day.band}")
        }
        val desk = DailyTotals.resolve(minuteSteps = 5_112, minuteKcal = 300, minuteKcalFloor = 190, summary = day(counted(2, 12, 0), falseReset))
        assertEquals(5_112, desk.steps)
        assertEquals(255, desk.activeKcal)
        // This one did start over: what it had counted before is still in the minutes.
        val real = DailyTotals.resolve(
            minuteSteps = 9_000, minuteKcal = 530, minuteKcalFloor = 340,
            summary = day(counted(1, 1_000, 50, stepsBefore = 5_000, kcalBefore = 250), counted(2, 3_000, 150)),
        )
        assertEquals(9_000, real.steps)
        assertEquals(450, real.activeKcal)
    }

    @Test
    fun aZeroRightAfterAReconnectTakesNothingFromTheOtherBand() {
        val zero = counted(1, 0, 0, stepsBefore = 5_000, kcalBefore = 250)
        val resolved = DailyTotals.resolve(minuteSteps = 8_000, minuteKcal = 470, minuteKcalFloor = 300, summary = day(zero, counted(2, 3_000, 150)))
        assertEquals(8_000, resolved.steps)
        assertEquals(400, resolved.activeKcal)
        assertEquals(8_100, resolved.withLive(live(1, 5_100)).steps)
    }

    @Test
    fun threeBandsAreCountedLikeTwo() {
        val day = day(counted(3, 1_000, 60), counted(1, 5_000, 250), counted(2, 12, 0))
        val resolved = DailyTotals.resolve(minuteSteps = 6_012, minuteKcal = 370, minuteKcalFloor = 240, summary = day)
        assertEquals(6_012, resolved.steps)
        assertEquals(310, resolved.activeKcal)
        assertEquals(6_032, resolved.withLive(live(3, 1_020)).steps)
    }
}
