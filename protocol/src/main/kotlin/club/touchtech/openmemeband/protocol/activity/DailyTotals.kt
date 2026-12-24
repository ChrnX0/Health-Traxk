package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt

/**
 * Reconciles a day's per-minute activity sums, the band's daily summary, and live counters.
 *
 * Normally the band's daily summary is preferred for active calories because per-minute
 * `active_kcal` is rounded to an integer each minute (only a rough sum), and the live stream's
 * calorie field doesn't match the band's own figure (see [DailyActivity.withLive]). When
 * the band resets mid-day, its counters restart from zero while earlier minutes remain stored:
 *
 * 1. [mergeSummary] preserves pre-reset totals in the summary row by accumulating offsets across
 *    resets on the same day.
 * 2. [resolve] detects when a stored summary is incomplete relative to the day's stored minutes
 *    (e.g. a reset that happened before offsets existed, before any summary synced, or after a
 *    re-parse of raw files) and falls back to the per-minute sum so pre-reset calories are kept.
 * 3. [DailyActivity.withLive] applies live steps without letting a post-reset band counter
 *    overwrite earlier steps, while still ticking live above the stored totals. Live calories are not
 *    used once a summary exists: the 8/47 calorie field runs well above the band's own daily figure.
 * 4. [offsetsAreFalse] sets aside a reset that never happened: right after a reconnect the band can
 *    send a transient zero and then resume its real count. Once the band's own counters cover the day's
 *    stored minutes again, banked offsets would count the morning twice, so [resolve] ignores them. The
 *    stored offsets stay: minutes can lag the summary within a sync, and a real reset must survive that.
 *
 * A phone can know more than one band, and each counts only what it saw. Their counters are never compared
 * with one another as if one band had gone back; see [resolveSeveral].
 */
public object DailyTotals {
    /** Minimum step deficit (alongside a >33% shortfall) to treat a summary/live counter as incomplete. */
    private const val STEP_DEFICIT_MIN = 200

    /** Minimum kcal deficit below the per-minute floor (alongside a >33% shortfall) to treat a counter as incomplete. */
    private const val KCAL_FLOOR_DEFICIT_MIN = 50

    /** Minimum per-minute kcal to treat a zero summary/live calorie counter as incomplete. */
    private const val ZERO_KCAL_MIN = 20

    /** Minimum drop when detecting a mid-day band reset (requires >=25% drop if the other counter didn't grow, or >50% alone). */
    private const val MAJOR_KCAL_DROP = 20
    private const val MAJOR_STEPS_DROP = 50

    /**
     * How far the day's minute steps may run ahead of the band's own counter and still count as covered
     * by it, at least: the band's summary lags fresh minute records while the wearer walks during a sync.
     */
    private const val COVER_STEPS_SLACK = 150

    /** Steps that must have held up before a calorie-only drop is read as a glitch rather than a reset. */
    private const val STEPS_HELD_MIN = 500

    /** Banked steps from which per-minute steps alone decide whether a reset was real. */
    private const val STEPS_DECIDE_MIN = 300

    /** Slack for the per-minute calorie sum against the band's own counter, at least. */
    private const val COVER_KCAL_SLACK = 20

    /** Summary counters stored for a day, including any pre-reset session offsets. */
    public data class SummaryCounters(
        val steps: Int?,
        val activeKcal: Int?,
        val stepsOffset: Int = 0,
        val stepsBand: Int? = null,
        val kcalOffset: Int = 0,
        val kcalBand: Int? = null,
        /** Which of the phone's bands counted this; the first one is 1. */
        val band: Int = 1,
        /** What each of the phone's other bands counted of the same day. */
        val others: List<SummaryCounters> = emptyList(),
    ) {
        /** The band's own count with what it had counted before a reset, leaving out what an import knew. */
        internal val countedSteps: Int? get() = stepsBand?.plus(stepsOffset)
        internal val countedKcal: Int? get() = kcalBand?.plus(kcalOffset)
    }

    /** Result of folding a newly synced daily summary into an existing band-sourced day row. */
    public data class MergedCounters(
        val steps: Int?,
        val activeKcal: Int?,
        val stepsOffset: Int,
        val stepsBand: Int?,
        val kcalOffset: Int,
        val kcalBand: Int?,
        val reset: Boolean,
    )

    /** Resolved day totals for steps and active calories, plus the context needed for live updates. */
    public data class DailyActivity(
        val steps: Int?,
        val activeKcal: Int?,
        /** True when [activeKcal] came from the coarse per-minute sum instead of a complete summary. */
        val activeKcalEstimated: Boolean = false,
        val minuteSteps: Int? = null,
        val minuteKcalFloor: Int? = null,
        val stepsOffset: Int = 0,
        val stepsBand: Int? = null,
        val kcalOffset: Int = 0,
        val kcalBand: Int? = null,
        /** Whose counters these are: the band that synced the day last. */
        val band: Int = 1,
        /** The steps in [steps] that only the phone's other bands saw. */
        val stepsElsewhere: Int = 0,
        /** All the steps those other bands counted, also the ones [band] saw too. */
        val stepsOthers: Int = 0,
    ) {
        /**
         * Distance only comes minute by minute. True when the day's own count of steps runs well ahead of the
         * stored minutes, so that the distance beside it is a minimum.
         */
        public val distanceIsPartial: Boolean get() = steps != null && minuteSteps != null && minuteSteps * 20L < steps * 19L

        /**
         * Overlays live counters for today without letting a post-reset watch counter drop totals.
         *
         * Only steps come from the live stream. Its calorie field doesn't match what the band shows: on a
         * Band 10 it read 549 kcal while the band's face and its synced summary said 453-454 (2026-12-16).
         * So calories stay on the synced summary (kept fresh by syncing while a screen watches), and the
         * live figure only stands in, as an estimate, for a day with no calories at all.
         */
        public fun withLive(live: RealtimeStats?): DailyActivity {
            if (live == null) return this
            val mergedKcal = activeKcal ?: live.calories
            val estimated = if (activeKcal == null) live.calories != null else activeKcalEstimated
            return copy(
                steps = live.steps?.let { if (live.band == band) stepsWith(it) else stepsWithAnother(it) } ?: steps,
                activeKcal = mergedKcal,
                activeKcalEstimated = estimated,
            )
        }

        private fun stepsWith(live: Int): Int {
            val liveReset = isReset(stepsBand, null, live, null)
            // The band's live counter already covers the day's recorded minutes: banked steps are from a
            // reset that never happened (e.g. a transient zero summary just after a reconnect).
            val liveCoversMinutes = minuteSteps != null && stepsOffset > 0 &&
                minuteSteps - stepsElsewhere <= live + maxOf(COVER_STEPS_SLACK, stepsOffset / 2)
            val liveSteps = stepsElsewhere + when {
                liveCoversMinutes -> live
                liveReset -> (stepsOffset + (stepsBand ?: 0)) + live
                else -> stepsOffset + live
            }
            val liveIncomplete = isIncomplete(
                steps = liveSteps,
                activeKcal = null,
                minuteSteps = minuteSteps,
                minuteKcal = null,
                minuteKcalFloor = null,
            )
            return when {
                liveIncomplete && steps != null && stepsBand != null -> {
                    val delta = (live - stepsBand).coerceAtLeast(0)
                    maxOf(steps + delta, liveSteps)
                }
                else -> maxOf(steps ?: 0, liveSteps)
            }
        }

        /**
         * The band heard now isn't the one that synced last. What is stored of it was as old as its own last sync, so only what it
         * counted beyond that is new. With nothing stored of it nobody knows how much of its count the other band saw too.
         */
        private fun stepsWithAnother(live: Int): Int {
            val more = if (stepsOthers > 0) (live - stepsOthers).coerceAtLeast(0) else 0
            return maxOf((steps ?: 0) + more, live)
        }

        public companion object {
            public val EMPTY: DailyActivity = DailyActivity(null, null)
        }
    }

    /**
     * Lower bound on true active calories from a list of per-minute `active_kcal` readings: even
     * if every active minute was rounded up by almost 1 kcal, true kcal is at least `sum(max(0, k - 1))`.
     */
    public fun kcalFloor(minuteKcals: Iterable<Int?>): Int? {
        var count = 0
        var floor = 0
        for (k in minuteKcals) {
            if (k != null) {
                count++
                if (k > 1) floor += k - 1
            }
        }
        return if (count > 0) floor else null
    }

    /** True when the band's raw daily counters dropped materially because the band reset mid-day. */
    public fun isReset(prevSteps: Int?, prevKcal: Int?, newSteps: Int?, newKcal: Int?): Boolean {
        // A real reset restarts both counters. Steps that held up after a meaningful count mean only the
        // calorie counter glitched (the band can send 0 kcal right after a reconnect), not a reset.
        if (newSteps != null && prevSteps != null && prevSteps >= STEPS_HELD_MIN && newSteps >= prevSteps) return false
        val stepsDidNotGrow = newSteps == null || prevSteps == null || newSteps <= prevSteps
        val kcalDidNotGrow = newKcal == null || prevKcal == null || newKcal <= prevKcal
        val materialStepsDrop = newSteps != null && prevSteps != null &&
            prevSteps - newSteps >= MAJOR_STEPS_DROP && newSteps * 4L <= prevSteps * 3L
        val materialKcalDrop = newKcal != null && prevKcal != null &&
            prevKcal - newKcal >= MAJOR_KCAL_DROP && newKcal * 4L <= prevKcal * 3L
        val majorKcalDrop = newKcal != null && prevKcal != null &&
            prevKcal - newKcal >= MAJOR_KCAL_DROP && newKcal * 2L < prevKcal
        val majorStepsDrop = newSteps != null && prevSteps != null &&
            prevSteps - newSteps >= MAJOR_STEPS_DROP && newSteps * 2L < prevSteps
        return (materialStepsDrop && kcalDidNotGrow) || (materialKcalDrop && stepsDidNotGrow) || majorKcalDrop || majorStepsDrop
    }

    /**
     * True when [stepsOffset]/[kcalOffset] were banked by a reset that never happened: the band's own
     * counters ([stepsBand], [kcalBand]) already cover all the activity the day's stored minutes recorded.
     * After a real reset the band's counter restarts and can't cover the pre-reset minutes. Only for
     * minutes that are up to date with the summary; with lagging minutes it can wrongly say true.
     *
     * Per-minute steps are exact: after a real reset the minutes hold about band + offset, after a false
     * one about band alone, and the test splits the difference (minutes may run ahead during a sync).
     * Calories are rounded per minute, so their floor only vetoes (it alone proves a real reset when it
     * exceeds the midpoint), and their sum decides only when too few steps were banked to tell, such as
     * a reset after a stationary bike ride.
     */
    public fun offsetsAreFalse(
        stepsBand: Int?,
        kcalBand: Int?,
        stepsOffset: Int,
        kcalOffset: Int,
        minuteSteps: Int?,
        minuteKcal: Int?,
        minuteKcalFloor: Int?,
    ): Boolean {
        if (stepsOffset <= 0 && kcalOffset <= 0) return false
        if (stepsBand == null || minuteSteps == null) return false
        // A band at zero (the transient reconnect glitch itself, or a fresh real reset) covers nothing.
        if (stepsBand <= 0 && (kcalBand ?: 0) <= 0) return false
        if (minuteSteps > stepsBand + maxOf(COVER_STEPS_SLACK, stepsOffset / 2)) return false
        if (kcalOffset <= 0) return true
        if (kcalBand == null) return false
        val kcalMidpoint = kcalBand + maxOf(COVER_KCAL_SLACK, kcalOffset / 2)
        if (minuteKcalFloor != null && minuteKcalFloor > kcalMidpoint) return false
        if (stepsOffset >= STEPS_DECIDE_MIN) return true
        return minuteKcal != null && minuteKcal <= kcalMidpoint
    }

    /** A stored total larger than the band's own counter explains: an import knew more of that day. */
    private fun aboveCounter(total: Int?, offset: Int, band: Int?): Int? =
        total?.takeIf { band != null && it > offset + band }

    private fun Int?.atLeast(floor: Int?): Int? = listOfNotNull(this, floor).maxOrNull()

    /** Merges a newly arrived band summary into an existing band-sourced summary for the same day. */
    public fun mergeSummary(prev: SummaryCounters, newSteps: Int?, newKcal: Int?): MergedCounters {
        val oldBandSteps = prev.stepsBand ?: prev.steps
        val oldBandKcal = prev.kcalBand ?: prev.activeKcal
        val reset = isReset(oldBandSteps, oldBandKcal, newSteps, newKcal)
        val stepsOffset = if (reset) prev.stepsOffset + (oldBandSteps ?: 0) else prev.stepsOffset
        val kcalOffset = if (reset) prev.kcalOffset + (oldBandKcal ?: 0) else prev.kcalOffset
        val bandSteps = if (reset) newSteps else listOfNotNull(newSteps, oldBandSteps).maxOrNull()
        val bandKcal = if (reset) newKcal else listOfNotNull(newKcal, oldBandKcal).maxOrNull()
        val steps = when {
            bandSteps != null -> stepsOffset + bandSteps
            stepsOffset > 0 -> stepsOffset
            else -> prev.steps
        }.atLeast(aboveCounter(prev.steps, prev.stepsOffset, prev.stepsBand))
        val kcal = when {
            bandKcal != null -> kcalOffset + bandKcal
            kcalOffset > 0 -> kcalOffset
            else -> prev.activeKcal
        }.atLeast(aboveCounter(prev.activeKcal, prev.kcalOffset, prev.kcalBand))
        return MergedCounters(
            steps = steps,
            activeKcal = kcal,
            stepsOffset = stepsOffset,
            stepsBand = bandSteps,
            kcalOffset = kcalOffset,
            kcalBand = bandKcal,
            reset = reset,
        )
    }

    /** True when a summary or live counter clearly misses activity already recorded in `minutes`. */
    public fun isIncomplete(
        steps: Int?,
        activeKcal: Int?,
        minuteSteps: Int?,
        minuteKcal: Int?,
        minuteKcalFloor: Int?,
    ): Boolean {
        if (minuteSteps != null && steps != null && minuteSteps > steps) {
            val deficit = minuteSteps - steps
            if (deficit >= STEP_DEFICIT_MIN && steps * 3L < minuteSteps * 2L) return true
        }
        if (minuteKcalFloor != null && activeKcal != null && minuteKcalFloor > activeKcal) {
            val deficit = minuteKcalFloor - activeKcal
            if (deficit >= KCAL_FLOOR_DEFICIT_MIN && activeKcal * 3L < minuteKcalFloor * 2L) return true
        }
        if (activeKcal == 0 && minuteKcal != null && minuteKcal >= ZERO_KCAL_MIN) {
            return true
        }
        return false
    }

    /** Resolves stored per-minute aggregates and the stored daily summary into [DailyActivity]. */
    public fun resolve(
        minuteSteps: Int?,
        minuteKcal: Int?,
        minuteKcalFloor: Int?,
        summary: SummaryCounters?,
    ): DailyActivity {
        if (summary != null && summary.others.isNotEmpty()) return resolveSeveral(minuteSteps, minuteKcal, minuteKcalFloor, summary)
        val summary = summary?.withoutFalseOffsets(minuteSteps, minuteKcal, minuteKcalFloor)
        val steps = listOfNotNull(minuteSteps, summary?.steps).maxOrNull()
        val sKcal = summary?.activeKcal
        val summaryIncomplete = summary != null && isIncomplete(
            steps = summary.steps,
            activeKcal = sKcal,
            minuteSteps = minuteSteps,
            minuteKcal = minuteKcal,
            minuteKcalFloor = minuteKcalFloor,
        )
        val useSummaryKcal = sKcal != null && !summaryIncomplete
        val activeKcal = when {
            useSummaryKcal -> sKcal
            minuteKcal != null -> listOfNotNull(sKcal, minuteKcal).maxOrNull()
            else -> sKcal
        }
        return DailyActivity(
            steps = steps,
            activeKcal = activeKcal,
            activeKcalEstimated = !useSummaryKcal && activeKcal != null && (sKcal == null || activeKcal != sKcal),
            minuteSteps = minuteSteps,
            minuteKcalFloor = minuteKcalFloor,
            stepsOffset = summary?.stepsOffset ?: 0,
            stepsBand = summary?.stepsBand ?: summary?.steps,
            kcalOffset = summary?.kcalOffset ?: 0,
            kcalBand = summary?.kcalBand ?: summary?.activeKcal,
            band = summary?.band ?: 1,
        )
    }

    /**
     * A day that more than one band counted. One may have lain on a desk, the wearer may have changed from one to the
     * other, or had both on. Only the minutes tell, since each of them holds the larger count of that minute: so the
     * steps are theirs, and never less than any one band's. The calories are those of the band with the most steps and,
     * of each other one, the share of the steps that nobody had counted yet.
     */
    private fun resolveSeveral(minuteSteps: Int?, minuteKcal: Int?, minuteKcalFloor: Int?, summary: SummaryCounters): DailyActivity {
        val all = listOf(summary) + summary.others
        // A stored total above what each band counted is an import's, which knew more of that day.
        val importedSteps = summary.steps?.takeIf { total -> all.all { total > (it.countedSteps ?: 0) } }
        val importedKcal = summary.activeKcal?.takeIf { total -> all.all { total > (it.countedKcal ?: 0) } }
        // Whether a band's own reset was real shows in the minutes that the other bands don't account for.
        fun left(sum: Int?, others: Int) = sum?.let { (it - others).coerceAtLeast(0) }
        val counts = all.map { one ->
            val steps = all.sumOf { it.stepsBand ?: 0 } - (one.stepsBand ?: 0)
            val kcal = all.sumOf { it.kcalBand ?: 0 } - (one.kcalBand ?: 0)
            one.withoutFalseOffsets(left(minuteSteps, steps), left(minuteKcal, kcal), left(minuteKcalFloor, kcal))
        }
        val steps = (counts.map { it.countedSteps } + minuteSteps + importedSteps).filterNotNull().maxOrNull()
        var seen = 0
        var shares = 0.0
        for (count in counts.sortedWith(compareByDescending<SummaryCounters> { it.countedSteps ?: 0 }.thenByDescending { it.countedKcal ?: 0 })) {
            val its = count.countedSteps ?: 0
            val new = minOf((steps ?: 0) - seen, its)
            if (new > 0) shares += (count.countedKcal ?: 0) * new.toDouble() / its
            seen += new
        }
        val counted = (counts.map { it.countedKcal } + shares.roundToInt().takeIf { it > 0 } + importedKcal).filterNotNull().maxOrNull()
        val fromMinutes = minuteKcal?.takeIf {
            counted == null || (it > counted && isIncomplete(seen, counted, minuteSteps, minuteKcal, minuteKcalFloor))
        }
        val own = counts.first()
        val others = counts.drop(1).sumOf { it.countedSteps ?: 0 }
        return DailyActivity(
            steps = steps,
            activeKcal = fromMinutes ?: counted,
            activeKcalEstimated = fromMinutes != null,
            minuteSteps = minuteSteps,
            minuteKcalFloor = minuteKcalFloor,
            stepsOffset = own.stepsOffset,
            stepsBand = own.stepsBand,
            kcalOffset = own.kcalOffset,
            kcalBand = own.kcalBand,
            band = own.band,
            stepsElsewhere = ((steps ?: 0) - (own.countedSteps ?: 0)).coerceIn(0, others),
            stepsOthers = others,
        )
    }

    private fun SummaryCounters.withoutFalseOffsets(minuteSteps: Int?, minuteKcal: Int?, minuteKcalFloor: Int?): SummaryCounters {
        val counter = stepsBand ?: return this
        if (!offsetsAreFalse(counter, kcalBand, stepsOffset, kcalOffset, minuteSteps, minuteKcal, minuteKcalFloor)) return this
        return copy(steps = counter, activeKcal = kcalBand ?: activeKcal, stepsOffset = 0, kcalOffset = 0)
    }
}
