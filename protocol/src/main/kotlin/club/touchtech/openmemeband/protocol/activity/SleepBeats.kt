package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/** Which beats of a night can be counted on, by their place in [rr]. The one account of it for [NightlyHrv], which tells the rules, [NightBreathing] and [NightPauses]. */
internal class SleepBeats(private val rr: RrIntervals, start: Long, end: Long, segments: List<SleepSegment>) {
    private val session = start * 1000 until end * 1000
    private val staged = segments.isNotEmpty()
    private val sleep = segments.filter { it.stage in ASLEEP }.map { it.start * 1000 until it.end * 1000 }

    /** Whether it came during the sleep: of the whole session when no stages are known. */
    fun asleep(i: Int): Boolean = rr.timesMs[i].let { t -> t in session && (!staged || sleep.any { t in it }) }

    /** Whether it comes directly after the beat before it in the list, with none lost between them. */
    fun follows(i: Int): Boolean = i > 0 && rr.timesMs[i] > rr.timesMs[i - 1] &&
        abs((rr.timesMs[i] - rr.timesMs[i - 1]) - rr.intervalsMs[i]) <= ADJACENT_SLACK_MS

    /** Whether its interval can be the one between two heartbeats, and is no jump from the beat before. */
    fun normal(i: Int): Boolean = inRange(i) &&
        !(follows(i) && inRange(i - 1) && abs(rr.intervalsMs[i] - rr.intervalsMs[i - 1]) > NightlyHrv.MAX_CHANGE * rr.intervalsMs[i - 1])

    private fun inRange(i: Int) = rr.intervalsMs[i] in NightlyHrv.MIN_RR_MS..NightlyHrv.MAX_RR_MS

    companion object {
        /** Beats this far off their interval from the beat before are not "directly after" it. */
        private const val ADJACENT_SLACK_MS = 100

        val ASLEEP = setOf(SleepStage.LIGHT, SleepStage.DEEP, SleepStage.REM, SleepStage.SLEEPING)
    }
}
